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

    public DevTest() {
        // network guard and the local skin stand-in, before the title screen (-Dfzclient.netguard=true: for any mode)
        if ("lobbyhitch".equals(MODE) || Boolean.getBoolean("fzclient.netguard")) LobbyHitchTest.early();
    }

    @SubscribeEvent
    public void onRender(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) SpikeTrace.frame();   // -Dfzclient.spikes=<ms>
        if ("lightcheck".equals(MODE)) LightCheckTest.frame(event);
        if ("soundqueue".equals(MODE)) SoundQueueTest.frame(event);
        if ("brackets".equals(MODE)) BracketTest.frame(event);
        if (event.phase == TickEvent.Phase.START && "chunks".equals(MODE)) ChunkBench.frame();
        if (event.phase == TickEvent.Phase.START && "perfprof".equals(MODE)) PerfScene.frame(event.renderTickTime);
        if ("itemcache".equals(MODE)) ItemCacheTest.frame(event);
        if ("worldhitch".equals(MODE)) WorldHitchTest.frame(event);
        if ("looktune".equals(MODE)) LookTuneTest.frame(event);
        if ("decor".equals(MODE)) DecorTest.frame(event);
        if ("lobbyhitch".equals(MODE)) LobbyHitchTest.frame(event);
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START && "perfprof".equals(MODE)) PerfScene.tickStart();
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        int t = ++ticks;
        if ("models".equals(MODE)) {
            if (t == 60) models(mc);
            return;
        }
        if ("pvcalc".equals(MODE)) {
            if (t == 60) {
                // the expected texts are Japanese: the test game's saved language must not matter
                int lang = Modules.langChoice.index;
                Modules.langChoice.index = 0;
                try { pvCalc(); } finally { Modules.langChoice.index = lang; }
                mc.shutdown();
            }
            return;
        }
        if ("acsynth".equals(MODE)) {
            // cheat detection with made-up players, no world needed
            if (t == 40) {
                dev.fzkc.fzhud.anticheat.AcSelfTest.run();
                mc.shutdown();
            }
            return;
        }
        if ("acrec".equals(MODE)) {
            // cheat detection with a real /fzac rec file kept outside the mod (-Dfzclient.acrec=<file>)
            if (t == 40) {
                dev.fzkc.fzhud.anticheat.AcSelfTest.runRec(System.getProperty("fzclient.acrec", ""));
                mc.shutdown();
            }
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
        if ("macwin".equals(MODE)) {
            // the window on a Mac (or with -Dfzclient.macwindow=true), no world needed
            try { MacWindowTest.tick(mc, t); } catch (ReflectiveOperationException e) { LOG.error("macwin FAIL", e); mc.shutdown(); }
            return;
        }
        if ("coslink".equals(MODE)) {
            cosLink(mc, t);
            return;
        }
        if (dev.fzkc.fzhud.billiards.BilliardDevTest.noWorld(mc, t, MODE)) return;   // bilsim, bilnet
        if ("srvswitch".equals(MODE) && ServerSwitchTest.noWorld(mc)) return;   // after leaving for another server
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
        // no saved world (the test Macs): a flat one
        if (t == 210 && mc.theWorld == null && !mc.isIntegratedServerRunning() && Boolean.getBoolean("fzclient.testworld")) {
            mc.launchIntegratedServer("fztest", "fztest", new net.minecraft.world.WorldSettings(0,
                    net.minecraft.world.WorldSettings.GameType.CREATIVE, false, false, net.minecraft.world.WorldType.FLAT));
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
        else if ("pvfresh".equals(MODE)) pvFresh(mc, w);
        else if ("denick".equals(MODE)) denick(w);
        else if ("denickshare".equals(MODE)) denickShare(w);
        else if ("settings".equals(MODE)) settings(mc, w);
        else if ("mods".equals(MODE)) mods(mc, w);
        else if ("pause".equals(MODE)) pause(mc, w);
        else if ("f3".equals(MODE)) f3(mc, w);
        else if ("skin".equals(MODE)) skin(w);
        else if ("hitbox".equals(MODE)) hitbox(mc, w);
        else if ("keys".equals(MODE)) keys(mc, w);
        else if ("f3win".equals(MODE)) f3win(mc, w);
        else if ("xbutton".equals(MODE)) xbutton(mc, w);
        else if ("ime".equals(MODE)) ime(mc, w);
        else if ("romaji".equals(MODE)) romaji(mc, w);
        else if ("romajiin".equals(MODE)) romajiIn(mc, w);
        else if ("chunks".equals(MODE)) ChunkBench.tick(mc, w);
        else if ("perfprof".equals(MODE)) PerfScene.tick(mc, w);   // the Bed Wars-like frame-time scene (-Dfzclient.perfvar)
        else if ("fontpages".equals(MODE)) FontPagesTest.tick(mc, w);   // letter pictures read ahead: the same as the game's own
        else if ("glowsign".equals(MODE)) GlowSignTest.tick(mc, w);   // text on a sign with a glowing picture (OptiFine draws it twice)
        else if ("bigpictures".equals(MODE)) BigPicturesTest.tick(mc, w);   // big pictures, moving capes and CPU numbers got in the background
        else if ("brackets".equals(MODE)) BracketTest.tick(mc, w);   // full-width brackets and what comes after them, on every screen
        else if ("menulook".equals(MODE)) MenuLookTest.tick(mc, w);   // a picture of every menu, for each style in -Dfzclient.styles
        else if ("lookfix".equals(MODE)) LookFixTest.tick(mc, w);   // small differences from the game's own look
        else if ("waits".equals(MODE)) WaitsTest.tick(mc, w);   // files, skins, pets, music helpers: nothing holds up the game's thread
        else if ("coslook".equals(MODE)) CosLookTest.tick(mc, w);   // pictures of the player with a cape: Cosmetics page, title screen, module page
        else if ("chunkgrid".equals(MODE)) ChunkGridTest.tick(mc, w);   // the grid of chunk objects of a new world: the same, but faster
        else if ("terrainguard".equals(MODE)) TerrainGuardTest.tick(mc, w);   // no "OpenGL Error: 1281" in chat: hidden leaves, terrain of a world that is gone
        else if ("itemcache".equals(MODE)) ItemCacheTest.tick(mc, w);   // item vertex cache: the same picture with and without
        else if ("vc".equals(MODE)) vc(mc, w);
        else if ("badge".equals(MODE)) badge(mc, w);
        else if ("cmds".equals(MODE)) cmds(mc, w);
        else if ("chatsize".equals(MODE)) chatSize(mc, w);
        else if ("hudedit".equals(MODE)) hudEdit(mc, w);
        else if ("sneak".equals(MODE)) sneak(mc, w);
        else if ("bwhud".equals(MODE)) bwHud(mc, w);
        else if ("hudedit2".equals(MODE)) hudEdit2(mc, w);
        else if ("fixes".equals(MODE)) fixes(mc, w);
        else if ("anticheat".equals(MODE)) dev.fzkc.fzhud.anticheat.AcGameTest.tick(mc, w);
        else if ("acreplay".equals(MODE)) dev.fzkc.fzhud.anticheat.AcGameTest.replayTick(mc, w);
        else if ("fzlink".equals(MODE)) {
            // /fzlink: a bad code shows the usage, a good one with an offline account says "Microsoft only"
            if (w == 40) net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzlink 12");
            if (w == 60) net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzlink 123456");
            if (w == 140) { LOG.info("fzlink done"); mc.shutdown(); }
        }
        else if ("tagalert".equals(MODE)) tagAlert(mc, w);
        else if ("bwteam".equals(MODE)) bwTeam(mc, w);
        else if ("recruit".equals(MODE)) recruit(mc, w);
        else if ("recruit2".equals(MODE)) recruit2(mc, w);
        else if ("autogl".equals(MODE)) AutoGlTest.tick(mc, w);
        else if ("srvswitch".equals(MODE)) ServerSwitchTest.tick(mc, w);   // Esc menu: switch server
        else if ("worldhitch".equals(MODE)) WorldHitchTest.tick(mc, w);   // stalls when the server moves you to another world
        else if ("looktune".equals(MODE)) LookTuneTest.tick(mc, w);   // Color Grading: pictures of every preset, hooks, FPS, shader trips (-Dfzclient.lookphase)
        else if ("nametaglook".equals(MODE)) NametagLookTest.tick(mc, w);   // nametags: pictures of each look (standing, sneaking, behind a wall)
        else if ("hitchwatch".equals(MODE)) HitchWatchTest.tick(mc, w);   // the hitch recorder: made-up stalls are logged with the right method
        else if ("lobbyhitch".equals(MODE)) LobbyHitchTest.tick(mc, w);   // a crowded Hypixel lobby (no network): frame times, hitch log, sampler
        else if ("itemshader".equals(MODE)) ItemCacheTest.shaderTick(mc, w);   // a shader pack switched on and off in the world
        else if ("names".equals(MODE)) EntityNamesTest.tick(mc, w);   // hologram names kept by EntityNames = the game's own
        else if ("decor".equals(MODE)) DecorTest.tick(mc, w);   // 1500 decorative armor stands: frame time per kind
        else if ("romajidict".equals(MODE)) RomajiDictTest.tick(mc, w);   // the romaji conversion's own dictionary (Google stubbed)
        else if ("hychat".equals(MODE)) HyChatTest.tick(mc, w);
        else if ("hudlink".equals(MODE)) HudLinkTest.tick(mc, w);   // the launcher drawing the VC HUDs (fake launcher)
        else if ("mellowgap".equals(MODE)) MellowGapTest.tick(mc, w);   // the features added after comparing with Mellow
        else if ("startlist".equals(MODE)) StartListTest.tick(mc, w);   // the game start list: late teams, Duels, no teams, tags without stats
        else if ("pcallout".equals(MODE)) PartyCalloutTest.tick(mc, w);   // party callout: one team named in party chat at made-up Bed Wars starts
        else if ("recruitstats".equals(MODE)) RecruitStatsTest.tick(mc, w);   // recruit pickup: limits on stars, FKDR and WLR
        else if ("settingslook".equals(MODE)) SettingsLookTest.tick(mc, w);   // pictures of the settings screen and the module grid
        else if ("splitmig".equals(MODE)) SplitMigrationTest.tick(mc, w);   // Chat / Overlay split: saved values, old preset codes, module switches
        else if ("relayout".equals(MODE)) RelayoutTest.tick(mc, w);   // the 2.0.9 module list: old config files and share codes moved by Relayout
        else if ("hudreal".equals(MODE)) HudRealTest.tick(mc, w);   // the same with the real launcher (its link from stdin)
        else if ("levelhead".equals(MODE)) levelhead(mc, w);
        else if (MODE.startsWith("bil")) dev.fzkc.fzhud.billiards.BilliardDevTest.tick(mc, w, MODE);   // billiards, bilgate
        else if ("winkey".equals(MODE)) { if (w == 40) Modules.winKey.enabled = true; if (w == 1400) { Modules.winKey.enabled = false; LOG.info("winkey done"); mc.shutdown(); } }
    }

    /**
     * Tag alert in a made-up waiting lobby: two tagged players at once ring once, a third 1 s later rings again only
     * after the 2 s gap, nobody rings twice; then the chat stats lines are allowed while waiting and not after the start.
     */
    private void tagAlert(Minecraft mc, int w) {
        if (w == 40) {
            Modules.statsTagAlert.value = true;
            Modules.statsTagAlertLine.value = true;
            Modules.statsChatWhen.index = 0;
            dev.fzkc.fzhud.stats.TagAlert.devWaiting("Alpha", "Bravo");
        }
        if (w == 60) {
            LOG.info("tagalert sounds after first two: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 1)");
            dev.fzkc.fzhud.stats.TagAlert.devWaiting("Charlie");
        }
        if (w == 75) LOG.info("tagalert sounds 0.75 s after Charlie: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 1, held back)");
        if (w == 110) LOG.info("tagalert sounds after the gap: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 2)");
        if (w == 120) net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, "tagalert.png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        if (w == 160) {
            LOG.info("tagalert sounds, nobody new: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 2)");
            LOG.info("chat stats waiting: " + dev.fzkc.fzhud.stats.ChatStats.lineAllowed() + " (want true)");
            dev.fzkc.fzhud.stats.TagAlert.devPhase(1);
            LOG.info("chat stats started: " + dev.fzkc.fzhud.stats.ChatStats.lineAllowed() + " (want false)");
            Modules.statsChatWhen.index = 1;
            LOG.info("chat stats started, games too: " + dev.fzkc.fzhud.stats.ChatStats.lineAllowed() + " (want true)");
            Modules.statsChatWhen.index = 0;
            Modules.statsChatStart.value = true;
            dev.fzkc.fzhud.stats.TagAlert.devWaiting("Alpha", "Delta");   // at the start: only Delta is new
            dev.fzkc.fzhud.stats.TagAlert.devPhase(1);
        }
        if (w == 180) {
            LOG.info("tagalert sounds, Delta waits for the start list: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 2)");
            dev.fzkc.fzhud.stats.TagAlert.devStartList("Alpha");   // the start list shows Alpha's tag (announced 7 s ago): rings again
            LOG.info("tagalert sounds at the start list: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 3), Alpha named "
                    + dev.fzkc.fzhud.stats.TagAlert.devNamed("Alpha") + ", Delta named " + dev.fzkc.fzhud.stats.TagAlert.devNamed("Delta") + " (want true, false)");
        }
        if (w == 240) {
            LOG.info("tagalert sounds after the list, Delta's own line after the gap: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 4), Delta named "
                    + dev.fzkc.fzhud.stats.TagAlert.devNamed("Delta") + " (want true), lines " + dev.fzkc.fzhud.stats.TagAlert.devLines + " (want 4)");
            dev.fzkc.fzhud.stats.TagAlert.devStartList("Alpha");   // announced 3 s ago: no second sound
        }
        if (w == 270) {
            LOG.info("tagalert sounds, start list again right away: " + dev.fzkc.fzhud.stats.TagAlert.devSounds + " (want 4)");
            dev.fzkc.fzhud.stats.TagAlert.devOff();
            LOG.info("tagalert done");
            mc.shutdown();
        }
    }

    private boolean teamChatBefore, teamAlertsBefore, teamBadgeBefore;

    /** Puts you into a made-up scoreboard team with this prefix (null = no team). */
    private static void myTeam(Minecraft mc, String id, String prefix) {
        net.minecraft.scoreboard.Scoreboard sb = mc.theWorld.getScoreboard();
        String me = mc.thePlayer.getName();
        if (sb.getPlayersTeam(me) != null) sb.removePlayerFromTeams(me);
        if (prefix == null) return;
        net.minecraft.scoreboard.ScorePlayerTeam t = sb.getTeam(id);
        if (t == null) t = sb.createTeam(id);
        t.setNamePrefix(prefix);
        sb.addPlayerToTeam(me, id);
    }

    private static String prefixTeam(Minecraft mc, String prefix) {
        net.minecraft.scoreboard.Scoreboard sb = mc.theWorld.getScoreboard();
        String id = "fzpfx" + Integer.toHexString(prefix.hashCode());
        net.minecraft.scoreboard.ScorePlayerTeam t = sb.getTeam(id);
        if (t == null) t = sb.createTeam(id);
        t.setNamePrefix(prefix);
        dev.fzkc.fzhud.feature.BedwarsTeam.Team r = dev.fzkc.fzhud.feature.BedwarsTeam.ofPrefix(t);
        return r == null ? "none" : r.word;
    }

    // ------------------------------------------------------------------ recruit pickup

    /** One step of the recruit check: what happens first, the chat lines fed, the names that must be sent. */
    private static final class RcCase {
        final String label;
        final Runnable pre;
        final String[] lines, expect;

        RcCase(String label, Runnable pre, String[] lines, String... expect) {
            this.label = label;
            this.pre = pre;
            this.lines = lines;
            this.expect = expect;
        }
    }

    private final java.util.List<String> rcSent = new java.util.ArrayList<String>();
    private java.util.List<RcCase> rcCases;
    private int rcPass, rcFail;

    private static String[] L(String... s) { return s; }

    /**
     * -Dfzclient.uitest=recruit: party recruit pickup in a made-up Hypixel lobby. The names that would be sent go to a
     * list instead of the server; each step feeds chat lines, then checks what was sent (the clock is moved 4 s ahead
     * after each check, minutes ahead where a step says so). Then the settings page (Japanese and English).
     */
    private void recruit(final Minecraft mc, int w) {
        final String me = mc.thePlayer.getName();
        if (w == 30) {
            dev.fzkc.fzhud.chat.RecruitPickup.devLobby = true;
            dev.fzkc.fzhud.chat.RecruitPickup.devShift = 0;
            dev.fzkc.fzhud.chat.RecruitPickup.devReset();
            dev.fzkc.fzhud.chat.RecruitPickup.devSend = new java.util.function.Consumer<String>() {
                @Override public void accept(String name) { rcSent.add(name); }
            };
            Modules.chat.enabled = Modules.recruit.enabled = true;
            Modules.recruitOn.value = true;
            Modules.recruit2.value = true;
            Modules.recruit3.value = false;
            Modules.recruit4.value = true;
            Modules.recruitWords.value = "";
            Modules.recruitExclude.value = "";
            Modules.recruitDelay.value = 0;
            Modules.recruitWait.value = 5;
            Modules.recruitNotice.value = true;
            final Runnable none = null;
            java.util.List<RcCase> c = new java.util.ArrayList<RcCase>();
            c.add(new RcCase("ranked 2/4", none, L("§b[MVP§c+§b] Foo§f: bw 4s 2/4 /p Foo"), "Foo"));
            c.add(new RcCase("unranked 1/2", none, L("§7Bar§7: 1/2 duels"), "Bar"));
            c.add(new RcCase("full 3/3 (3 off too)", none, L("§a[VIP] Baz§f: 3/3 full thx")));
            c.add(new RcCase("full 4/4", none, L("§6[MVP§c++§6] Qux§f: 4/4 lol")));
            c.add(new RcCase("level + guild tag", none, L("§7[123✫] §b[MVP§c+§b] LvlGuy §3[GLD]§f: need 1/4 for 4v4"), "LvlGuy"));
            c.add(new RcCase("dates / hp", none, L("§7Dater§7: see you 12/13", "§7Dater2§7: 11/30/26 event",
                    "§7HpGuy§7: he had 1/2 hp lol", "§7Dater3§7: 1/3/26 was fun", "§7Url§7: hypixel.net/2/4")));
            c.add(new RcCase("channels / npc / system", none, L("§9Party §8> §b[MVP§c+§b] PartyGuy§f: 2/4",
                    "§2Guild > §7GuildGuy §2[TAG]§f: 1/2 bw", "§3Officer > §7OffGuy§f: 1/2", "§dFrom §7DmGuy§7: 1/2",
                    "§dTo §7DmGuy2§7: 1/4 bw", "§e[NPC] Bob§f: 1/2", "§aFriend > §7Pal §ejoined.", "§9P > §7PGuy§f: 2/4",
                    "§9Co-op > §7CoopGuy§f: 1/2", "§eYou are now in the 2/4 queue")));
            c.add(new RcCase("own post", none, L("§7" + me + "§7: 1/2 anyone", "§b[MVP§c+§b] " + me + "§f: 2/4 bw")));
            c.add(new RcCase("own post under a nick", new Runnable() { public void run() {
                        mc.ingameGUI.getChatGUI().addToSentMessages("bw 2/4 nick test");
                    } }, L("§b[MVP§c+§b] NickMe§f: bw 2/4 nick test")));
            c.add(new RcCase("nick again 1 min later", new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devShift += 60_000L; } },
                    L("§7NickMe§7: 1/2 again")));
            c.add(new RcCase("same text from someone else later", none, L("§7Copycat§7: bw 2/4 nick test"), "Copycat"));
            c.add(new RcCase("size 3 not picked", none, L("§7Trio§7: 2/3 sw")));
            c.add(new RcCase("two different fractions", none, L("§7Multi§7: 1/2 or 2/4")));
            c.add(new RcCase("full-width 2/4", none, L("§7Zen§7: ２／４ bw"), "Zen"));
            c.add(new RcCase("keyword bw", new Runnable() { public void run() { Modules.recruitWords.value = "bw, 4s"; } },
                    L("§7KwNo§7: 1/2 duels", "§7KwYes§7: BW 1/2"), "KwYes"));
            c.add(new RcCase("keyword cleared", new Runnable() { public void run() { Modules.recruitWords.value = ""; } },
                    L("§7KwNo§7: 1/2 duels"), "KwNo"));
            c.add(new RcCase("same poster inside wait", none, L("§b[MVP§c+§b] Foo§f: 3/4 bw")));
            c.add(new RcCase("same poster after 5 min", new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devShift += 5 * 60_000L; } },
                    L("§b[MVP§c+§b] Foo§f: 3/4 bw"), "Foo"));
            c.add(new RcCase("two at once: one now", none, L("§7RateA§7: 1/2", "§7RateB§7: 1/4"), "RateA"));
            c.add(new RcCase("two at once: second 3 s later", none, L(), "RateB"));
            c.add(new RcCase("not a lobby", new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devLobby = false; } },
                    L("§7NotLobby§7: 1/2")));
            c.add(new RcCase("switched off", new Runnable() { public void run() {
                        dev.fzkc.fzhud.chat.RecruitPickup.devLobby = true;
                        Modules.recruitOn.value = false;
                    } }, L("§7OffGuy2§7: 1/2")));
            c.add(new RcCase("on again, 11 min later", new Runnable() { public void run() {
                        Modules.recruitOn.value = true;
                        dev.fzkc.fzhud.chat.RecruitPickup.devShift += 11 * 60_000L;
                    } }, L()));
            for (int i = 1; i <= 25; i++) {
                String n = String.format("Burst%02d", i);
                c.add(new RcCase("burst " + i, none, L("§7" + n + "§7: 1/2 bw"), i <= 20 ? new String[]{n} : new String[0]));
            }
            c.add(new RcCase("9 min after the pause: still paused", new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devShift += 9 * 60_000L; } },
                    L("§7StillPaused§7: 1/2 bw")));
            c.add(new RcCase("10 min after the pause: resumes", new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devShift += 60_000L; } }, L()));
            c.add(new RcCase("after the pause", none, L("§7AfterPause§7: 2/4 bw"), "AfterPause"));
            rcCases = c;
        }
        if (rcCases == null || w < 40) return;
        int i = (w - 40) / 8, r = (w - 40) % 8;
        if (i < rcCases.size()) {
            RcCase c = rcCases.get(i);
            if (r == 0) {
                if (c.pre != null) c.pre.run();
                for (String s : c.lines) serverChat(mc, s);
            }
            if (r == 5) {
                boolean ok = rcSent.equals(java.util.Arrays.asList(c.expect));
                if (ok) rcPass++; else rcFail++;
                LOG.info("recruit " + (ok ? "PASS" : "FAIL") + " [" + c.label + "] sent=" + rcSent + " want=" + java.util.Arrays.asList(c.expect));
                rcSent.clear();
                if (c.label.equals("burst 20")) LOG.info("recruit paused after 20: " + dev.fzkc.fzhud.chat.RecruitPickup.devPaused() + " (want true)");
                if (c.label.startsWith("9 min")) {
                    boolean p = dev.fzkc.fzhud.chat.RecruitPickup.devPaused();
                    if (p) rcPass++; else rcFail++;
                    LOG.info("recruit " + (p ? "PASS" : "FAIL") + " [still paused flag] paused=" + p + " (want true)");
                }
                if (c.label.startsWith("10 min after")) {
                    boolean p = !dev.fzkc.fzhud.chat.RecruitPickup.devPaused();
                    if (p) rcPass++; else rcFail++;
                    LOG.info("recruit " + (p ? "PASS" : "FAIL") + " [resumed flag] paused=" + !p + " (want false)");
                }
                dev.fzkc.fzhud.chat.RecruitPickup.devShift += 4000;
                if (c.label.equals("level + guild tag")) shot(mc, "recruit_chat");
            }
            return;
        }
        int s = w - 40 - rcCases.size() * 8;
        if (s == 0) {
            LOG.info("recruit result: " + rcPass + " pass, " + rcFail + " fail");
            dev.fzkc.fzhud.chat.RecruitPickup.devSend = null;
            dev.fzkc.fzhud.chat.RecruitPickup.devLobby = false;
            mc.ingameGUI.getChatGUI().clearChatMessages();   // the notices would show through the settings picture
            Modules.recruitWords.value = "bw";
            set = dev.fzkc.fzhud.gui.SettingsScreen.devOpen("recruit", null);   // its own module now (was a page of Chat)
            mc.displayGuiScreen(set);
        }
        if (s == 20) shot(mc, "recruit_settings_ja");
        if (s == 25) {
            langBefore = Modules.langChoice.index;
            Modules.langChoice.index = 1;
        }
        if (s == 45) shot(mc, "recruit_settings_en");
        if (s == 50) {
            Modules.langChoice.index = langBefore;
            mc.displayGuiScreen(null);
            Modules.recruitOn.value = false;
            Modules.recruit2.value = Modules.recruit3.value = Modules.recruit4.value = false;
            Modules.recruitWords.value = "";
            dev.fzkc.fzhud.chat.RecruitPickup.devShift = 0;
            dev.fzkc.fzhud.chat.RecruitPickup.devReset();
        }
        if (s == 60) {
            LOG.info("recruit done");
            mc.shutdown();
        }
    }

    /** One step of the recruit2 check: before, the chat lines, right after them, the names sent, the picks left waiting (-1 = any). */
    private static final class Rc2Case {
        final String label;
        final Runnable pre, post;
        final String[] lines, expect;
        final int queued;

        Rc2Case(String label, Runnable pre, String[] lines, Runnable post, int queued, String... expect) {
            this.label = label;
            this.pre = pre;
            this.lines = lines;
            this.post = post;
            this.queued = queued;
            this.expect = expect;
        }
    }

    private java.util.List<Rc2Case> rc2Cases;
    private final java.util.Set<String> rc2Gone = new java.util.HashSet<String>();

    private static Runnable rcRun(final Runnable r) { return r; }

    /**
     * -Dfzclient.uitest=recruit2: the exclude words and the delay of the recruit pickup in a made-up lobby (names go to a
     * list, not the server). Each step: before, chat lines, right after; 5 ticks later the names sent and the picks still
     * waiting are checked, then the clock moves 4 s ahead. Delay steps use 2 s, so a pick is not sent in the step that
     * feeds it and is sent (or must not be) in the next one.
     */
    private void recruit2(final Minecraft mc, int w) {
        if (w == 30) {
            dev.fzkc.fzhud.chat.RecruitPickup.devLobby = true;
            dev.fzkc.fzhud.chat.RecruitPickup.devShift = 0;
            dev.fzkc.fzhud.chat.RecruitPickup.devReset();
            dev.fzkc.fzhud.chat.RecruitPickup.devSend = new java.util.function.Consumer<String>() {
                @Override public void accept(String name) { rcSent.add(name); }
            };
            dev.fzkc.fzhud.chat.RecruitPickup.devPresent = new java.util.function.Predicate<String>() {
                @Override public boolean test(String name) { return !rc2Gone.contains(name); }
            };
            Modules.chat.enabled = Modules.recruit.enabled = true;
            Modules.recruitOn.value = true;
            Modules.recruit2.value = true;
            Modules.recruit3.value = false;
            Modules.recruit4.value = true;
            Modules.recruitWords.value = "";
            Modules.recruitExclude.value = "";
            Modules.recruitDelay.value = 0;
            Modules.recruitWait.value = 5;
            Modules.recruitNotice.value = true;
            final Runnable none = null;
            java.util.List<Rc2Case> c = new java.util.ArrayList<Rc2Case>();
            // ---- exclude words
            c.add(new Rc2Case("exclude word", rcRun(new Runnable() { public void run() { Modules.recruitExclude.value = "duels, solo"; } }),
                    L("§7ExA§7: 1/2 duels", "§7ExB§7: bw 2/4"), none, 0, "ExB"));
            c.add(new Rc2Case("exclude full-width word, any case", rcRun(new Runnable() { public void run() { Modules.recruitExclude.value = "ＤＵＥＬＳ"; } }),
                    L("§7ExC§7: 1/2 Duels", "§7ExD§7: ＳＯＬＯ 1/2"), none, 0, "ExD"));
            c.add(new Rc2Case("exclude looks at the post, not the name", rcRun(new Runnable() { public void run() { Modules.recruitExclude.value = "duels"; } }),
                    L("§7DuelsFan§7: 1/2 bw"), none, 0, "DuelsFan"));
            c.add(new Rc2Case("exclude wins over a keyword", rcRun(new Runnable() { public void run() {
                        Modules.recruitWords.value = "bw";
                        Modules.recruitExclude.value = "solo";
                    } }), L("§7ExE§7: bw solo 1/2", "§7ExF§7: BW 1/2"), none, 0, "ExF"));
            c.add(new Rc2Case("blank exclude entries ignored", rcRun(new Runnable() { public void run() {
                        Modules.recruitWords.value = "";
                        Modules.recruitExclude.value = " , 、 ,";
                    } }), L("§7ExG§7: 1/2 duels"), none, 0, "ExG"));
            // ---- delay
            c.add(new Rc2Case("delay 2 s: waits", rcRun(new Runnable() { public void run() {
                        Modules.recruitExclude.value = "";
                        Modules.recruitDelay.value = 2;
                    } }), L("§7DlA§7: 1/2 bw"), none, 1));
            c.add(new Rc2Case("delay 2 s: sent after it", none, L(), none, 0, "DlA"));
            c.add(new Rc2Case("delay: world change drops it", none, L("§7DlB§7: 1/2 bw"),
                    rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devWorldChange(); } }), 0));
            c.add(new Rc2Case("delay: not sent after the world change", none, L(), none, 0));
            c.add(new Rc2Case("delay: switched off drops it", none, L("§7DlC§7: 1/2 bw"),
                    rcRun(new Runnable() { public void run() { Modules.recruitOn.value = false; } }), 0));
            c.add(new Rc2Case("delay: not sent when on again", rcRun(new Runnable() { public void run() { Modules.recruitOn.value = true; } }), L(), none, 0));
            c.add(new Rc2Case("delay: lobby left drops it", none, L("§7DlD§7: 1/2 bw"),
                    rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devLobby = false; } }), 0));
            c.add(new Rc2Case("delay: not sent back in a lobby", rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devLobby = true; } }), L(), none, 0));
            c.add(new Rc2Case("delay: stale post dropped", none, L("§7DlE§7: 1/2 bw"),
                    rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devShift += 20_000L; } }), 0));
            c.add(new Rc2Case("delay: poster already sent", none, L("§7DlF§7: 1/2 bw"),
                    rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devMarkSent("DlF"); } }), 0));
            c.add(new Rc2Case("delay: poster left the lobby", none, L("§7DlG§7: 1/2 bw"),
                    rcRun(new Runnable() { public void run() { rc2Gone.add("DlG"); } }), 0));
            c.add(new Rc2Case("delay: poster stays", none, L("§7DlH§7: 1/2 bw"), none, 1));
            c.add(new Rc2Case("delay: poster stays, sent", none, L(), none, 0, "DlH"));
            c.add(new Rc2Case("delay: two posts wait", none, L("§7OrdA§7: 1/2 bw", "§7OrdB§7: 2/4 bw"), none, 2));
            c.add(new Rc2Case("delay: first in order", none, L(), none, 1, "OrdA"));
            c.add(new Rc2Case("delay: second after the 3 s gap", none, L(), none, 0, "OrdB"));
            c.add(new Rc2Case("delay: excluded never waits", rcRun(new Runnable() { public void run() { Modules.recruitExclude.value = "duels"; } }),
                    L("§7ExH§7: 1/2 duels"), none, 0));
            c.add(new Rc2Case("delay: settings changed while waiting drops it", none,
                    L("§7FcA§7: bw solo 1/2", "§7FcB§7: 1/2 bw"), rcRun(new Runnable() { public void run() {
                        Modules.recruitExclude.value = "solo";   // FcA is now excluded
                        Modules.recruit2.value = false;          // FcB's size is now off
                    } }), 0));
            c.add(new Rc2Case("delay: not sent after the settings change", rcRun(new Runnable() { public void run() {
                        Modules.recruitExclude.value = "";
                        Modules.recruit2.value = true;
                    } }), L(), none, 0));
            c.add(new Rc2Case("delay: queue full, the newest is not taken", none,
                    L("§7QfA§7: 1/2 bw", "§7QfB§7: 1/2 bw", "§7QfC§7: 1/2 bw", "§7QfD§7: 1/2 bw", "§7QfE§7: 1/2 bw", "§7QfF§7: 1/2 bw"), none, 5));
            c.add(new Rc2Case("delay: queue full, the oldest is sent first", none, L(),
                    rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devWorldChange(); } }), 0, "QfA"));
            c.add(new Rc2Case("delay 0: right away", rcRun(new Runnable() { public void run() {
                        Modules.recruitExclude.value = "";
                        Modules.recruitDelay.value = 0;
                    } }), L("§7NowA§7: 1/2"), none, 0, "NowA"));
            // ---- the burst pause drops a waiting pick (11 minutes on, so the sends above no longer count)
            for (int i = 1; i <= 19; i++) {
                String n = String.format("Burst%02d", i);
                Runnable pre = i > 1 ? none : rcRun(new Runnable() { public void run() { dev.fzkc.fzhud.chat.RecruitPickup.devShift += 11 * 60_000L; } });
                c.add(new Rc2Case("burst " + i, pre, L("§7" + n + "§7: 1/2 bw"), none, 0, n));
            }
            c.add(new Rc2Case("burst 20 and one more wait", rcRun(new Runnable() { public void run() { Modules.recruitDelay.value = 2; } }),
                    L("§7Burst20§7: 1/2 bw", "§7Waiter§7: 2/4 bw"), none, 2));
            c.add(new Rc2Case("burst 20 sent, pause drops the waiting one", none, L(), none, 0, "Burst20"));
            c.add(new Rc2Case("paused: not sent", none, L(), none, 0));
            rc2Cases = c;
        }
        if (rc2Cases == null || w < 40) return;
        int i = (w - 40) / 8, r = (w - 40) % 8;
        if (i < rc2Cases.size()) {
            Rc2Case c = rc2Cases.get(i);
            if (r == 0) {
                if (c.pre != null) c.pre.run();
                for (String s : c.lines) serverChat(mc, s);
                if (c.post != null) c.post.run();
            }
            if (r == 5) {
                int q = dev.fzkc.fzhud.chat.RecruitPickup.devQueued();
                boolean ok = rcSent.equals(java.util.Arrays.asList(c.expect)) && (c.queued < 0 || q == c.queued);
                if (ok) rcPass++; else rcFail++;
                LOG.info("recruit2 " + (ok ? "PASS" : "FAIL") + " [" + c.label + "] sent=" + rcSent + " want=" + java.util.Arrays.asList(c.expect)
                        + " waiting=" + q + " want=" + c.queued);
                rcSent.clear();
                if (c.label.startsWith("burst 20 sent")) {
                    boolean p = dev.fzkc.fzhud.chat.RecruitPickup.devPaused();
                    if (p) rcPass++; else rcFail++;
                    LOG.info("recruit2 " + (p ? "PASS" : "FAIL") + " [paused after 20] paused=" + p + " (want true)");
                }
                dev.fzkc.fzhud.chat.RecruitPickup.devShift += 4000;
            }
            return;
        }
        int s = w - 40 - rc2Cases.size() * 8;
        if (s == 0) {
            LOG.info("recruit2 result: " + rcPass + " pass, " + rcFail + " fail");
            dev.fzkc.fzhud.chat.RecruitPickup.devSend = null;
            dev.fzkc.fzhud.chat.RecruitPickup.devPresent = null;
            dev.fzkc.fzhud.chat.RecruitPickup.devLobby = false;
            Modules.recruitOn.value = false;
            Modules.recruit2.value = Modules.recruit3.value = Modules.recruit4.value = false;
            Modules.recruitWords.value = "";
            Modules.recruitExclude.value = "";
            Modules.recruitDelay.value = 0;
            dev.fzkc.fzhud.chat.RecruitPickup.devShift = 0;
            dev.fzkc.fzhud.chat.RecruitPickup.devReset();
        }
        if (s == 10) {
            LOG.info("recruit2 done");
            mc.shutdown();
        }
    }

    /**
     * -Dfzclient.uitest=bwteam: your team colour at a made-up Bed Wars start. A grey waiting-lobby team is not taken,
     * the "§cR " team gives Red once (a second start line does not repeat it), the badge, the sidebar's "YOU" line when
     * there is no team (Blue), English (Green), and giving up after 10 s. Pictures: screenshots/bwteam_*.png.
     */
    private void bwTeam(Minecraft mc, int w) {
        dev.fzkc.fzhud.hud.HudElement badge = hud("bwteam");
        if (w == 30) {
            saveHud();
            badge.resetPosition();   // an earlier run may have saved another place
            teamChatBefore = Modules.chat.enabled;
            teamAlertsBefore = Modules.chatAlerts.enabled;
            teamBadgeBefore = badge.enabled;
            langBefore = Modules.langChoice.index;
            Modules.langChoice.index = 0;
            Modules.chat.enabled = Modules.chatAlerts.enabled = true;
            badge.enabled = true;
            dev.fzkc.fzhud.feature.BedwarsTeam.devOn = true;
            dev.fzkc.fzhud.stats.TagAlert.devPhase(0);   // the waiting lobby
            mc.thePlayer.rotationPitch = -10;
            mc.gameSettings.thirdPersonView = 0;
            LOG.info("bwteam prefixes: §cR =" + prefixTeam(mc, "§cR ") + " §9B=" + prefixTeam(mc, "§9B") + " §c§lR§r =" + prefixTeam(mc, "§c§lR§r ")
                    + " §8S =" + prefixTeam(mc, "§8S ") + " §7G =" + prefixTeam(mc, "§7G ") + " §fW =" + prefixTeam(mc, "§fW ")
                    + " §7=" + prefixTeam(mc, "§7") + " §7[VIP] =" + prefixTeam(mc, "§7[VIP] ") + " §cB =" + prefixTeam(mc, "§cB ")
                    + " §a[MVP+] =" + prefixTeam(mc, "§a[MVP+] ") + " R (no colour)=" + prefixTeam(mc, "R ")
                    + " (want Red Blue Red Gray Gray White none none none none Red)");
            myTeam(mc, "fzwait", "§7");
            sidebar(mc, "§7 11/30/26 §8m12A", " ", "§fMap: §aLighthouse", "§fPlayers: §a7/8", "  ", "§fStarting in §a5s", "   ", "§ewww.hypixel.net");
        }
        if (w == 80) {
            LOG.info("bwteam waiting team=" + name(dev.fzkc.fzhud.feature.BedwarsTeam.team()) + " titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " (want none 0)");
            myTeam(mc, "fzred", "§cR ");
            sidebar(mc, bwLines("§fDiamond II in §a4:59"));
            serverChat(mc, "§f§l    Protect your bed and destroy the enemy beds.");
            dev.fzkc.fzhud.stats.TagAlert.devPhase(1);
        }
        if (w == 125) {
            LOG.info("bwteam start team=" + name(dev.fzkc.fzhud.feature.BedwarsTeam.team()) + " from=" + dev.fzkc.fzhud.feature.BedwarsTeam.devFrom
                    + " titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " active=" + badge.active() + " (want Red team 1 true)");
            shot(mc, "bwteam_badge");
        }
        if (w == 140) serverChat(mc, "§f§l    Protect your bed and destroy the enemy beds.");   // once per game
        if (w == 200) {
            LOG.info("bwteam second start line titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " (want 1)");
            badge.enabled = true;
        }
        if (w == 230) {
            LOG.info("bwteam badge after 3 s: hud enabled=" + badge.enabled + " active=" + badge.active() + " (want true false)");
            // a new game with no team: the sidebar's YOU line (Blue)
            myTeam(mc, null, null);
            sidebar(mc, "§7 11/30/26 §8m12A", " ", "§fDiamond II in §a4:59", "  ", "§cR §fRed: §a✔", "§9B §fBlue: §a✔ §7YOU", "   ", "§ewww.hypixel.net");
            dev.fzkc.fzhud.feature.BedwarsTeam.devNewGame();
        }
        if (w == 262) shot(mc, "bwteam_sidebar");
        if (w == 270) {
            LOG.info("bwteam sidebar team=" + name(dev.fzkc.fzhud.feature.BedwarsTeam.team()) + " from=" + dev.fzkc.fzhud.feature.BedwarsTeam.devFrom
                    + " titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " (want Blue sidebar 2)");
            // the HUD switch turned off: the page switch follows
            badge.enabled = false;
        }
        if (w == 275) {
            LOG.info("bwteam hud off: active-drawn=" + (badge.enabled && badge.active()) + " (want false)");
            badge.enabled = true;
            Modules.langChoice.index = 1;
            myTeam(mc, "fzgreen", "§aG ");
            dev.fzkc.fzhud.feature.BedwarsTeam.devNewGame();
        }
        if (w == 305) {
            LOG.info("bwteam english team=" + name(dev.fzkc.fzhud.feature.BedwarsTeam.team()) + " titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " (want Green team 3)");
            shot(mc, "bwteam_title_en");
        }
        if (w == 400) {
            shot(mc, "bwteam_badge_en");
            // nothing to find: gives up after 10 s, no title
            Modules.langChoice.index = 0;
            myTeam(mc, "fzwait", "§7");
            sidebar(mc, "§7 11/30/26 §8m12A", " ", "§fDiamond II in §a4:59", "  ", "§cR §fRed: §a✔", "   ", "§ewww.hypixel.net");
            dev.fzkc.fzhud.feature.BedwarsTeam.devNewGame();
        }
        if (w == 640) {
            LOG.info("bwteam nothing found team=" + name(dev.fzkc.fzhud.feature.BedwarsTeam.team()) + " titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " active=" + badge.active() + " (want none 3 false)");
            myTeam(mc, "fzred", "§cR ");   // too late: it gave up
        }
        if (w == 680) {
            LOG.info("bwteam after giving up team=" + name(dev.fzkc.fzhud.feature.BedwarsTeam.team()) + " titles=" + dev.fzkc.fzhud.feature.BedwarsTeam.devTitles + " (want none 3)");
            dev.fzkc.fzhud.feature.BedwarsTeam.devOn = false;
            LOG.info("bwteam not on Hypixel: badge active=" + badge.active() + " (want false)");
            dev.fzkc.fzhud.stats.TagAlert.devOff();
            myTeam(mc, null, null);
            restoreHud();
            Modules.chat.enabled = teamChatBefore;
            Modules.chatAlerts.enabled = teamAlertsBefore;
            badge.enabled = teamBadgeBefore;
            restoreLang();
            LOG.info("bwteam done");
            mc.shutdown();
        }
    }

    private static String name(dev.fzkc.fzhud.feature.BedwarsTeam.Team t) {
        return t == null ? "none" : t.word + " team";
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
        dev.fzkc.fzhud.cosmetic.SkinCache.Skin sk = dev.fzkc.fzhud.cosmetic.SkinCache.mojang(id, "Fuzuki_flan17");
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
    private static final String[] PV_STEPS = {"bw", "bw_total24", "bw_solo", "bw_day", "bw_day_solo", "bw_week_history",
            "bw_norecord", "bw_partial", "bw_noguild", "long_tip", "skin_tip", "note_tip", "bw_nodata", "duels", "duels_list", "duels_uhc", "duels_day", "tnttag", "tnttag_day", "bowspleef", "bw_week_old",
            "mm", "mm_day", "classic", "flat", "flat_day", "terminal", "terminal_day", "aurora", "aurora_day", "size70",
            "size70_long", "size130", "size130_long", "long", "jp", "jp_day", "jp_solo", "jp_size70", "jp_duels", "jp_mm",
            "right", "biglogo", "nick"};
    /** Technoblade's real UUID (looked up at the start), for the checks with real numbers. */
    private volatile java.util.UUID pvId;
    /** The player of the made-up pictures: only the public skin is real. */
    private static final String PV_SAMPLE = "Fuzuki_flan17";
    private volatile java.util.UUID pvSampleId;

    private java.util.UUID pvSample() { return pvSampleId != null ? pvSampleId : new java.util.UUID(1L, 1L); }

    private int pvFreshMode;
    private long pvFreshAt;
    private int pvLoads;

    /**
     * /pv fetches the player again every time: chat mode (fresh, reused within a few seconds, offline = the older copy
     * with a note), then the window (older copy with "更新中…", the new one, offline = the note).
     */
    private void pvFresh(Minecraft mc, int w) {
        net.minecraftforge.client.ClientCommandHandler cmd = net.minecraftforge.client.ClientCommandHandler.instance;
        if (w == 20) {
            pvFreshMode = Modules.statsPvMode.index;
            Modules.statsPvMode.index = 1;
            new Thread(() -> pvId = dev.fzkc.fzhud.stats.StatsCommand.lookup("Technoblade"), "FzClient-DevTest-Lookup").start();
        }
        if (w == 60) cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
        if (w == 200) {
            dev.fzkc.fzhud.stats.PlayerData d = pvId == null ? null : dev.fzkc.fzhud.stats.StatsApi.peek(pvId);
            check("first /pv fetched (" + (d == null ? "none" : d.source) + ")", d != null && System.currentTimeMillis() - d.fetchedAt < 15_000L);
            pvFreshAt = d == null ? 0 : d.fetchedAt;
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
        }
        if (w == 260) {
            dev.fzkc.fzhud.stats.PlayerData d = pvId == null ? null : dev.fzkc.fzhud.stats.StatsApi.peek(pvId);
            check("second /pv within 30 s reused the copy", d != null && d.fetchedAt == pvFreshAt);
        }
        if (w == 300 && pvId != null) {
            // two /pv at once: one request, both answered
            dev.fzkc.fzhud.stats.StatsApi.devForget(pvId);
            pvLoads = dev.fzkc.fzhud.stats.StatsApi.devPvLoads.get();
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
        }
        if (w == 420) {
            dev.fzkc.fzhud.stats.PlayerData d = pvId == null ? null : dev.fzkc.fzhud.stats.StatsApi.peek(pvId);
            int n = dev.fzkc.fzhud.stats.StatsApi.devPvLoads.get() - pvLoads;
            check("two /pv at once sent one request (" + n + ")", n == 1 && d != null && d.fetchedAt > pvFreshAt);
            if (d != null) pvFreshAt = d.fetchedAt;
        }
        if (w == 500) {
            if (pvId != null) dev.fzkc.fzhud.stats.StatsApi.devForget(pvId);
            dev.fzkc.fzhud.stats.StatsApi.devOffline = true;
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
        }
        if (w == 580) {
            dev.fzkc.fzhud.stats.PlayerData d = pvId == null ? null : dev.fzkc.fzhud.stats.StatsApi.peek(pvId);
            check("offline /pv kept the cached copy", d != null && d.fetchedAt == pvFreshAt);
            dev.fzkc.fzhud.stats.StatsApi.devOffline = false;
            // right after a failure: the older copy again, no new request
            pvLoads = dev.fzkc.fzhud.stats.StatsApi.devPvLoads.get();
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
        }
        if (w == 600) {
            check("/pv right after a failure sent no request",
                    dev.fzkc.fzhud.stats.StatsApi.devPvLoads.get() == pvLoads);
            logChat(mc, "pvfresh chat");
        }
        if (w == 610) shot(mc, "pvfresh_chat");
        if (w == 620) {
            if (pvId != null) dev.fzkc.fzhud.stats.StatsApi.devForget(pvId);
            Modules.statsPvMode.index = 0;
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");   // the window opens on the next tick
        }
        if (w == 623) shot(mc, "pvfresh_refreshing");
        if (w == 720) {
            // the key's last requests are kept for /pv
            String use = dev.fzkc.fzhud.stats.StatsApi.devKeyUse(300, 200, 100) + " " + dev.fzkc.fzhud.stats.StatsApi.devKeyUse(300, 20, 100)
                    + " " + dev.fzkc.fzhud.stats.StatsApi.devKeyUse(-1, -1, -1);
            check("background lookups wait when the key runs low (" + use + ")", "free held free".equals(use));
            shot(mc, "pvfresh_done");
            dev.fzkc.fzhud.stats.PlayerData d = pvId == null ? null : dev.fzkc.fzhud.stats.StatsApi.peek(pvId);
            check("window /pv fetched again (" + (d == null ? "none" : d.source) + ")", d != null && d.fetchedAt > pvFreshAt);
            pvFreshAt = d == null ? 0 : d.fetchedAt;
            pvLoads = dev.fzkc.fzhud.stats.StatsApi.devPvLoads.get();
            if (mc.currentScreen instanceof dev.fzkc.fzhud.gui.StatsScreen) {
                // well inside the 30 seconds in which a plain /pv shows the same copy; the second press does nothing
                ((dev.fzkc.fzhud.gui.StatsScreen) mc.currentScreen).devRefresh();
                ((dev.fzkc.fzhud.gui.StatsScreen) mc.currentScreen).devRefresh();
            }
        }
        if (w == 721) shot(mc, "pvfresh_button");
        for (int k = 725; k <= 785; k += 20) if (w == k) shot(mc, "pvfresh_button_" + k);
        if (w == 800) {
            dev.fzkc.fzhud.stats.PlayerData d = pvId == null ? null : dev.fzkc.fzhud.stats.StatsApi.peek(pvId);
            int n = dev.fzkc.fzhud.stats.StatsApi.devPvLoads.get() - pvLoads;
            check("the refresh button fetched again, once (" + n + ")", n == 1 && d != null && d.fetchedAt > pvFreshAt);
            dev.fzkc.fzhud.stats.StatsApi.devOffline = true;
            if (mc.currentScreen instanceof dev.fzkc.fzhud.gui.StatsScreen) ((dev.fzkc.fzhud.gui.StatsScreen) mc.currentScreen).devRefresh();
        }
        if (w == 830) {
            shot(mc, "pvfresh_button_failed");
            dev.fzkc.fzhud.stats.StatsApi.devOffline = false;
            mc.displayGuiScreen(null);
        }
        if (w == 900) {
            if (pvId != null) dev.fzkc.fzhud.stats.StatsApi.devForget(pvId);
            dev.fzkc.fzhud.stats.StatsApi.devOffline = true;
            cmd.executeCommand(mc.thePlayer, "/pv Technoblade");
        }
        if (w == 960) {
            shot(mc, "pvfresh_failed");
            check("offline window shows the cached copy", mc.currentScreen instanceof dev.fzkc.fzhud.gui.StatsScreen
                    && ((dev.fzkc.fzhud.gui.StatsScreen) mc.currentScreen).devData() != null);
        }
        if (w == 980) {
            dev.fzkc.fzhud.stats.StatsApi.devOffline = false;
            mc.displayGuiScreen(null);
            Modules.statsPvMode.index = pvFreshMode;
            dev.fzkc.fzhud.Config.save();
            LOG.info("pvfresh done");
            mc.shutdown();
        }
    }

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
            new Thread(() -> pvSampleId = dev.fzkc.fzhud.stats.StatsCommand.lookup(PV_SAMPLE), "FzClient-DevTest-Lookup").start();
        }
        if (w == 60) {
            check("skin of the sample player found", pvSampleId != null);
            pv = new dev.fzkc.fzhud.gui.StatsScreen(PV_SAMPLE, dev.fzkc.fzhud.stats.Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL);
            mc.displayGuiScreen(pv);
        }
        if (w == 61) shot(mc, "pv_loading");
        int start = 100, every = 25;
        if (w >= start && w < start + PV_STEPS.length * every && pv != null) {
            String step = PV_STEPS[(w - start) / every];
            int d = (w - start) % every;
            if (d == 0) pvStep(step);
            if (d == 20) shot(mc, "pv_" + step);
        }
        int end = start + PV_STEPS.length * every;
        if (w == end) {
            pvInject(null, null);
            dev.fzkc.fzhud.stats.Guilds.devPut(pvSample(), null);   // no made-up guild with the real numbers
            pvControls();
            // real numbers, of another player
            pvLook(pvStyle, pvSize, 1);
            pv = new dev.fzkc.fzhud.gui.StatsScreen("Technoblade", dev.fzkc.fzhud.stats.Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL);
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
        // a window with more room than the menu needs (the sizes only differ there)
        if (w == end + 210) {
            if (mc.isFullScreen()) mc.toggleFullscreen();
            try {
                org.lwjgl.opengl.Display.setDisplayMode(new org.lwjgl.opengl.DisplayMode(1600, 900));
            } catch (org.lwjgl.LWJGLException e) {
                LOG.info("pv window: " + e);
            }
        }
        String[] big = {"size130", "size130_long", "size70", "jp_day", "flat_day", "jp_duels", "size130_tnttag", "size130_total_long"};
        for (int i = 0; i < big.length; i++) {
            if (w == end + 230 + i * 25) pvStep(big[i]);
            if (w == end + 250 + i * 25) shot(mc, "pv_big_" + big[i]);
        }
        if (w == end + 230 + big.length * 25) {
            pvInject(null, null);
            dev.fzkc.fzhud.stats.Guilds.devPut(pvSample(), null);
            mc.displayGuiScreen(null);
            pvLook(pvStyle, pvSize, pvLang);
            dev.fzkc.fzhud.Config.save();
            LOG.info("pv done");
            mc.shutdown();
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
        Modules.uiPosition.index = 0;
        Modules.uiLogoSize.set(100);
    }

    /** Made-up period numbers for the window: from a service (Urchin), or from the history on this PC. */
    private void pvInject(dev.fzkc.fzhud.stats.PlayerData d, String from) {
        java.util.UUID id = pvSample();
        dev.fzkc.fzhud.stats.Sessions.devPut(id, dev.fzkc.fzhud.stats.History.Period.DAILY, null, 0);
        dev.fzkc.fzhud.stats.History.devPut(id, 0, null);
        if ("service".equals(from)) {
            java.util.Map<String, Long> m = lhCounters("wins_bedwars", 13, "losses_bedwars", 3, "final_kills_bedwars", 40,
                    "final_deaths_bedwars", 3, "kills_bedwars", 27, "deaths_bedwars", 81, "beds_broken_bedwars", 12, "beds_lost_bedwars", 3,
                    "Experience", 5450, "bedwars_level", 1);
            for (String k : new java.util.ArrayList<>(m.keySet())) {
                if (k.endsWith("_bedwars")) m.put("four_four_" + k, m.get(k) - (k.startsWith("wins") || k.startsWith("final_k") ? 1 : 0));
            }
            m.put("eight_one_wins_bedwars", 1L);
            m.put("eight_one_final_kills_bedwars", 1L);
            dev.fzkc.fzhud.stats.Sessions.devPut(id, dev.fzkc.fzhud.stats.History.Period.DAILY, m, 9_240_000L);
        } else if ("history".equals(from)) {
            java.util.Map<String, Long> m = new java.util.HashMap<>(d.counters);
            Object[] less = {"bw.w", 41, "bw.l", 60, "bw.fk", 133, "bw.fd", 72, "bw.k", 210, "bw.d", 190, "bw.bb", 77, "bw.bl", 70,
                    "bw.star", 6, dev.fzkc.fzhud.stats.PlayerData.BW_EXP, 31_240, "duels.w", 25, "duels.l", 4, "duels.k", 31, "duels.d", 6,
                    "mm.w", 4, "mm.g", 11, "mm.k", 19, "mm.d", 8, "mm.dw", 1, "mm.mw", 2, "mm.bk", 3, "tnttag.w", 1, "tnttag.k", 22, "tnttag.d", 17};
            for (int i = 0; i < less.length; i += 2) {
                Long v = m.get(less[i]);
                if (v != null) m.put((String) less[i], v - ((Number) less[i + 1]).longValue());
            }
            dev.fzkc.fzhud.stats.History.devPut(id, pvPartial ? 3 * 3600_000L : (pvOld ? 11L : 8L) * 24 * 3600_000L, m);
        }
    }

    private boolean pvPartial, pvOld;

    /** The /pv window's controls where they are drawn, at every size, place, language and game. */
    private void pvControls() {
        for (int size = 70; size <= 130; size += 10) {
            for (int lang = 0; lang < 2; lang++) {
                for (int pos = 0; pos < 3; pos++) {
                    pvLook(pvStyle, size, lang);
                    Modules.uiPosition.index = pos;
                    String bad = pv.devControls();
                    if (!bad.isEmpty() || size == 70 && pos == 0) check("pv controls at " + size + " %, language " + lang + ", place " + pos + ": " + bad, bad.isEmpty());
                }
            }
        }
        check("pv controls looked at in 42 layouts", true);
        pvLook(pvStyle, pvSize, 1);
    }

    private static void expect(String what, Object got, Object want) {
        check(what + ": " + got + (want.equals(got) ? "" : " (expected " + want + ")"), want.equals(got));
    }

    /** The numbers behind the /pv cards. */
    private static void pvCalc() {
        long p = 487_000L;
        expect("level at 0 exp", dev.fzkc.fzhud.stats.PvCards.devLevel(0), "0 0/500");
        expect("level at 499", dev.fzkc.fzhud.stats.PvCards.devLevel(499), "0 499/500");
        expect("level at 500", dev.fzkc.fzhud.stats.PvCards.devLevel(500), "1 0/1000");
        expect("level at 3499", dev.fzkc.fzhud.stats.PvCards.devLevel(3499), "2 1999/2000");
        expect("level at 7000", dev.fzkc.fzhud.stats.PvCards.devLevel(7000), "4 0/5000");
        expect("level just before a prestige", dev.fzkc.fzhud.stats.PvCards.devLevel(p - 1), "99 4999/5000");
        expect("level at a prestige", dev.fzkc.fzhud.stats.PvCards.devLevel(p), "100 0/500");
        expect("level at prestige 10", dev.fzkc.fzhud.stats.PvCards.devLevel(10 * p + 600), "1001 100/1000");
        expect("462 stars", dev.fzkc.fzhud.stats.PvCards.devLevel(4 * p + 7000 + 58 * 5000 + 2300), "462 2300/5000");
        expect("FKDR 2.13 after 40 / 3", dev.fzkc.fzhud.stats.PvCards.devChange(6390, 3000, 40, 3), "§a+0.01");
        expect("a ratio that fell", dev.fzkc.fzhud.stats.PvCards.devChange(100, 100, 0, 10), "§c-0.11");
        expect("a ratio that did not move", dev.fzkc.fzhud.stats.PvCards.devChange(100_000, 50_000, 2, 1), "§7+0");
        expect("a ratio from nothing", dev.fzkc.fzhud.stats.PvCards.devChange(10, 5, 10, 5), "§a+2.00");
        expect("share 15 of 16", dev.fzkc.fzhud.stats.PvCards.percent(15, 16), "94%");
        expect("share 1 of 32", dev.fzkc.fzhud.stats.PvCards.percent(1, 32), "3.1%");
        expect("share of nothing", dev.fzkc.fzhud.stats.PvCards.percent(0, 0), "0%");
        java.util.UUID id = new java.util.UUID(1L, 1L);
        // the cards themselves: a period from a change list, its modes, and the same player without experience or modes
        java.util.Map<String, Long> c = lhCounters("bw.star", 462, "bw.w", 1000, "bw.l", 1923, "bw.fk", 6390, "bw.fd", 3000, "bw.k", 5300,
                "bw.d", 10_000, "bw.bb", 1420, "bw.bl", 1000, "bw@solo.w", 100, "bw@solo.l", 192, "bw@fours.w", 800, "bw@fours.l", 1600,
                dev.fzkc.fzhud.stats.PlayerData.BW_EXP, 4 * p + 7000 + 58 * 5000 + 2300);
        dev.fzkc.fzhud.stats.PlayerData d = dev.fzkc.fzhud.stats.PlayerData.dev(id, "Test", false, c);
        dev.fzkc.fzhud.stats.Sessions.devPut(id, dev.fzkc.fzhud.stats.History.Period.DAILY, lhCounters("wins_bedwars", 13, "losses_bedwars", 3,
                "final_kills_bedwars", 40, "final_deaths_bedwars", 3, "four_four_wins_bedwars", 12, "four_four_losses_bedwars", 3,
                "eight_one_wins_bedwars", 1, "four_four_final_kills_bedwars", 30, "Experience", 5450), 9_240_000L);
        expect("period cards", pvSay(d, null, dev.fzkc.fzhud.stats.History.Period.DAILY),
                "§a+1.09 | §64.33 §613.33 | 16 | 1s 6.3%, 2s , 3s , 4s 94%, 4v4  | WLR §f0.52 §a+0.01, FKDR §f2.13 §a+0.01");
        expect("one mode of the period", pvSay(d, "fours", dev.fzkc.fzhud.stats.History.Period.DAILY), "92% 75% 0% 0%");
        dev.fzkc.fzhud.stats.Sessions.devPut(id, dev.fzkc.fzhud.stats.History.Period.DAILY, null, 0);
        // the guild's answer
        String hex = "00000000000000010000000000000001";
        String body = "{\"success\":true,\"guild\":{\"_id\":\"x\",\"name\":\"Example Guild\",\"members\":["
                + "{\"uuid\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"rank\":\"Guild Master\",\"expHistory\":{\"2026-12-18\":9}},"
                + "{\"uuid\":\"" + hex + "\",\"rank\":\"Officer\",\"joined\":1,\"expHistory\":{\"2026-12-18\":300000,\"2026-12-17\":33864,\"2026-12-16\":0}}],"
                + "\"ranks\":[{\"name\":\"Officer\",\"tag\":\"O\"}],\"tag\":\"EXMPL\",\"tagColor\":\"DARK_AQUA\",\"exp\":5}}";
        expect("guild", guildSay(body, hex), "Example Guild EXMPL §3 Officer 333864");
        expect("guild master", guildSay(body.replace(hex, "bb").replace("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", hex), hex), "Example Guild EXMPL §3 Guild Master 9");
        expect("old name of the master's rank", guildSay(body.replace("\"Officer\",\"joined\"", "\"GUILDMASTER\",\"joined\""), hex), "Example Guild EXMPL §3 Guild Master 333864");
        expect("guild without a tag", guildSay(body.replace("\"tag\":\"EXMPL\",\"tagColor\":\"DARK_AQUA\"", "\"tag\":null"), hex), "Example Guild null §7 Officer 333864");
        expect("no guild", guildSay("{\"success\":true,\"guild\":null}", hex), "none");
        expect("refused", guildSay("{\"success\":false,\"cause\":\"x\"}", hex), "error");
        // Duels titles: what is missing for the next level
        expect("duels progress", dev.fzkc.fzhud.stats.DuelsTitle.devProgress(dev.fzkc.fzhud.stats.PlayerData.dev(id, "T", false,
                lhCounters("duels.w", 4210)), dev.fzkc.fzhud.stats.Game.Mode.OVERALL), "105/600 990");
        // experience: read from a real answer's shape, kept out of the overlay's numbers, and in the history
        try {
            dev.fzkc.fzhud.stats.PlayerData r = dev.fzkc.fzhud.stats.PlayerData.devParse(id,
                    "{\"player\":{\"displayname\":\"T\",\"stats\":{\"Bedwars\":{\"Experience\":2245000.0,\"wins_bedwars\":3},\"Other\":{}}}}");
            expect("experience read", r.bedwarsExp() + " " + r.of(dev.fzkc.fzhud.stats.Game.BEDWARS), "2245000 {w=3}");
        } catch (java.io.IOException e) {
            check("experience read: " + e, false);
        }
        java.util.Map<String, Long> old = new java.util.HashMap<>(c);
        old.put("bw.w", 990L);
        old.put(dev.fzkc.fzhud.stats.PlayerData.BW_EXP, c.get(dev.fzkc.fzhud.stats.PlayerData.BW_EXP) - 5000L);
        dev.fzkc.fzhud.stats.History.devPut(id, 8L * 24 * 3600_000L, old);
        dev.fzkc.fzhud.stats.PvCards h = pvCards(d, null, dev.fzkc.fzhud.stats.History.Period.WEEKLY);
        expect("stars gained from the history", h.gained, "§a+1.00");
        expect("no modes in the history: no middle card", h.hasMid() + " " + h.side.size(), "false 4");
        old.remove(dev.fzkc.fzhud.stats.PlayerData.BW_EXP);
        old.put("bw.star", 460L);
        dev.fzkc.fzhud.stats.History.devPut(id, 8L * 24 * 3600_000L, old);
        expect("without experience: from the level", pvCards(d, null, dev.fzkc.fzhud.stats.History.Period.WEEKLY).gained, "§a+2");
        dev.fzkc.fzhud.stats.History.devPut(id, 0, null);
        c.remove(dev.fzkc.fzhud.stats.PlayerData.BW_EXP);
        expect("no experience, no bar", pvCards(dev.fzkc.fzhud.stats.PlayerData.dev(id, "T", false, c), null,
                dev.fzkc.fzhud.stats.History.Period.TOTAL).progress, -1f);
        pvCalcFixes(id);
        LOG.info("pvcalc done");
    }

    /** Cases that once went wrong: where a period starts, games with fields left out, unchanged periods, the guild's cache. */
    private static void pvCalcFixes(java.util.UUID id) {
        dev.fzkc.fzhud.stats.History.Period day = dev.fzkc.fzhud.stats.History.Period.DAILY, total = dev.fzkc.fzhud.stats.History.Period.TOTAL;
        dev.fzkc.fzhud.stats.Game bw = dev.fzkc.fzhud.stats.Game.BEDWARS, mm = dev.fzkc.fzhud.stats.Game.MURDER;
        dev.fzkc.fzhud.stats.PlayerData d = dev.fzkc.fzhud.stats.PlayerData.dev(id, "T", false, lhCounters("bw.w", 100, "bw.l", 50, "bw.fk", 300,
                "bw.fd", 60, "bw.ws", 3, "mm.w", 40, "mm.g", 90, "tnttag.w", 2));
        java.util.Map<String, Long> bwOnly = lhCounters("bw.w", 90, "bw.l", 48, "bw.fk", 270, "bw.fd", 58);
        // a source that only knows Bed Wars 26 h ago, one that knows every game 2 h ago
        dev.fzkc.fzhud.stats.History.devPut(id, 26 * 3600_000L, bwOnly);
        dev.fzkc.fzhud.stats.History.devAdd(id, 2 * 3600_000L, lhCounters("bw.w", 98, "bw.l", 50, "bw.fk", 290, "bw.fd", 60, "bw.ws", 1,
                "mm.w", 38, "mm.g", 85, "tnttag.w", 2));
        expect("period start: not another game's", pvStart(d, bw, day), "10 26h 0m -");
        expect("period start: the game's own", pvStart(d, mm, day), "2 2h 0m partial");
        expect("past 24 hours next to all time", pvCards(d, null, total).sideTitle + " " + pvCards(d, null, total).side.get(0).extra, "過去24時間 null");
        // last looked up five days ago: that is where the numbers start
        dev.fzkc.fzhud.stats.History.devPut(id, 5L * 24 * 3600_000L, bwOnly);
        expect("period start: an old snapshot", pvStart(d, bw, day), "10 5d 0h -");
        expect("five days are not the past 24 hours", pvCards(d, null, total).sideTitle, "1試合あたり");
        // a number the first snapshot does not have
        bwOnly.remove("bw.fd");
        dev.fzkc.fzhud.stats.History.devPut(id, 26 * 3600_000L, bwOnly);
        dev.fzkc.fzhud.stats.History.devAdd(id, 2 * 3600_000L, lhCounters("bw.w", 98, "bw.fd", 59));
        expect("period start: one late number",pvStart(d, bw, day) + " " + dev.fzkc.fzhud.stats.StatsCommand.view(d, bw, day).note.contains("一部"), "10 26h 0m - true");
        // a game with few numbers: every number on its own card, the last one saying what it is
        dev.fzkc.fzhud.stats.PlayerData tnt = dev.fzkc.fzhud.stats.PlayerData.dev(id, "T", false, lhCounters("tnttag.w", 37, "tnttag.k", 812, "tnttag.d", 655));
        dev.fzkc.fzhud.stats.History.devPut(id, 25 * 3600_000L, lhCounters("tnttag.w", 36, "tnttag.k", 800, "tnttag.d", 645));
        expect("tiles", pvTiles(tnt, total), "KDR, 勝ち, タッチ, 爆発, 過去24時間 KDR");
        expect("tiles of a period", pvTiles(tnt, day), "KDR, 勝ち, タッチ, 爆発, 通算 KDR");
        dev.fzkc.fzhud.stats.History.devPut(id, 0, null);
        // Murder Mystery: games without a win, and a role never won with
        expect("murder without wins", pvMurder(id, "mm.w", 0, "mm.g", 6, "mm.k", 2, "mm.d", 6), "games §f6 mid false ");
        expect("murder without detective wins", pvMurder(id, "mm.w", 10, "mm.g", 30, "mm.mw", 4), "games §f30 mid true 0 4 6 ");
        expect("murder, roles not given", pvMurder(id, "mm.w", 10, "mm.g", 30), "games §f30 mid false ");
        // nothing played: nothing gained; played without saying how much experience: not known
        d = dev.fzkc.fzhud.stats.PlayerData.dev(id, "T", false, lhCounters("bw.star", 462, "bw.w", 100, "bw.l", 50, dev.fzkc.fzhud.stats.PlayerData.BW_EXP, 2_245_000));
        dev.fzkc.fzhud.stats.Sessions.devPut(id, day, lhCounters(), 24 * 3600_000L);
        expect("stars gained without a game", pvCards(d, null, day).gained, "§7+0");
        dev.fzkc.fzhud.stats.Sessions.devPut(id, day, lhCounters("wins_bedwars", 2), 24 * 3600_000L);
        expect("stars gained, not said", String.valueOf(pvCards(d, null, day).gained), "null");
        dev.fzkc.fzhud.stats.Sessions.devPut(id, day, null, 0);
        expect("old guild answers", dev.fzkc.fzhud.stats.Guilds.devEvict(id, new java.util.UUID(2L, 2L)), "kept dropped");
        expect("guild pause: same key, another key, /refresh", dev.fzkc.fzhud.stats.Guilds.devPause(), "true false false");
    }

    /** "wins duration partial" of a period. */
    private static String pvStart(dev.fzkc.fzhud.stats.PlayerData d, dev.fzkc.fzhud.stats.Game g, dev.fzkc.fzhud.stats.History.Period p) {
        dev.fzkc.fzhud.stats.StatsCommand.View v = dev.fzkc.fzhud.stats.StatsCommand.view(d, g, p);
        dev.fzkc.fzhud.stats.PvCards c = dev.fzkc.fzhud.stats.PvCards.of(d, g, dev.fzkc.fzhud.stats.Game.Mode.OVERALL, p, v);
        return c.counts.get(0).value.substring(2) + " " + (c.left.isEmpty() ? "no times" : c.left.get(2).value.substring(2)) + (v.devPartial() ? " partial" : " -");
    }

    private static String pvTiles(dev.fzkc.fzhud.stats.PlayerData d, dev.fzkc.fzhud.stats.History.Period p) {
        dev.fzkc.fzhud.stats.Game g = dev.fzkc.fzhud.stats.Game.TNT_TAG;
        java.util.List<String> out = new java.util.ArrayList<>();
        for (dev.fzkc.fzhud.stats.PvCards.Item i : dev.fzkc.fzhud.stats.PvCards.of(d, g, dev.fzkc.fzhud.stats.Game.Mode.OVERALL, p,
                dev.fzkc.fzhud.stats.StatsCommand.view(d, g, p)).tiles) out.add(i.label);
        return String.join(", ", out);
    }

    private static String pvMurder(java.util.UUID id, Object... counters) {
        dev.fzkc.fzhud.stats.Game g = dev.fzkc.fzhud.stats.Game.MURDER;
        dev.fzkc.fzhud.stats.History.Period p = dev.fzkc.fzhud.stats.History.Period.TOTAL;
        dev.fzkc.fzhud.stats.PlayerData d = dev.fzkc.fzhud.stats.PlayerData.dev(id, "T", false, lhCounters(counters));
        dev.fzkc.fzhud.stats.PvCards c = dev.fzkc.fzhud.stats.PvCards.of(d, g, dev.fzkc.fzhud.stats.Game.Mode.OVERALL, p, dev.fzkc.fzhud.stats.StatsCommand.view(d, g, p));
        StringBuilder sb = new StringBuilder("games ").append(c.counts.get(1).value).append(" mid ").append(c.hasMid()).append(' ');
        for (dev.fzkc.fzhud.stats.PvCards.Share s : c.shares) sb.append(s.text).append(' ');
        return sb.toString();
    }

    private static dev.fzkc.fzhud.stats.PvCards pvCards(dev.fzkc.fzhud.stats.PlayerData d, String mode, dev.fzkc.fzhud.stats.History.Period p) {
        dev.fzkc.fzhud.stats.Game g = dev.fzkc.fzhud.stats.Game.BEDWARS;
        dev.fzkc.fzhud.stats.Game.Mode m = mode == null ? dev.fzkc.fzhud.stats.Game.Mode.OVERALL : g.mode(mode);
        return dev.fzkc.fzhud.stats.PvCards.of(d, g, m, p, dev.fzkc.fzhud.stats.StatsCommand.view(d, g, m, p));
    }

    private static String pvSay(dev.fzkc.fzhud.stats.PlayerData d, String mode, dev.fzkc.fzhud.stats.History.Period p) {
        dev.fzkc.fzhud.stats.PvCards c = pvCards(d, mode, p);
        StringBuilder sb = new StringBuilder();
        if (mode != null) {
            for (String s : c.parts) sb.append(sb.length() == 0 ? "" : " ").append(s.replaceAll("§.", "").replaceAll(".*?([0-9.]+%).*", "$1"));
            return sb.toString();
        }
        sb.append(c.gained).append(" | ").append(c.ratios.get(0).value).append(' ').append(c.ratios.get(1).value).append(" | ").append(c.midTitle).append(" | ");
        for (int i = 0; i < c.shares.size(); i++) sb.append(i == 0 ? "" : ", ").append(c.shares.get(i).label).append(' ').append(c.shares.get(i).text);
        for (int i = 0; i < 2; i++) sb.append(i == 0 ? " | " : ", ").append(c.side.get(i).label).append(' ').append(c.side.get(i).value).append(' ').append(c.side.get(i).extra);
        return sb.toString();
    }

    private static String guildSay(String body, String hex) {
        try {
            dev.fzkc.fzhud.stats.Guilds.Guild g = dev.fzkc.fzhud.stats.Guilds.devParse(body, hex);
            return g == null ? "none" : g.name + " " + g.tag + " " + g.color + " " + g.rank + " " + g.gexp;
        } catch (java.io.IOException e) {
            return "error";
        }
    }

    private void pvStep(String step) {
        dev.fzkc.fzhud.stats.Game g = dev.fzkc.fzhud.stats.Game.BEDWARS;
        dev.fzkc.fzhud.stats.Game.Mode m = null;
        dev.fzkc.fzhud.stats.History.Period p = dev.fzkc.fzhud.stats.History.Period.TOTAL;
        boolean list = false;
        java.util.UUID id = pvSample();
        boolean wide = step.contains("long");
        dev.fzkc.fzhud.stats.PlayerData d = wide ? dev.fzkc.fzhud.stats.PlayerData.sampleWide(id, "WWWWWWWWWWWWWWWW")
                : dev.fzkc.fzhud.stats.PlayerData.sample(id, PV_SAMPLE);
        pvLook(pvStyle, pvSize, step.startsWith("jp") ? 0 : 1);
        pvPartial = step.equals("bw_partial");
        pvOld = step.contains("old");
        pvInject(d, pvPartial || step.contains("history") || step.contains("old") || step.equals("tnttag_day") || step.equals("duels_day") || step.equals("mm_day") ? "history"
                : step.contains("day") || step.contains("24") || wide || step.equals("note_tip") ? "service" : null);
        String guild = "{\"guild\":{\"name\":\"" + (wide ? "Wonderful Wide Guild Name Here" : "Example Guild") + "\",\"tag\":\"" + (wide ? "WWWWWW" : "EXM")
                + "\",\"tagColor\":\"GOLD\",\"members\":[{\"uuid\":\"me\",\"rank\":\"Guild Master\",\"expHistory\":{\"a\":333864}}]}}";
        try {
            dev.fzkc.fzhud.stats.Guilds.devPut(id, step.equals("bw_noguild") || step.startsWith("tnttag") ? null : dev.fzkc.fzhud.stats.Guilds.devParse(guild, "me"));
        } catch (java.io.IOException e) {
            check("sample guild", false);
        }
        pv.devTags((String[]) null);
        if (wide) pv.devTags("Watcher", "§4[BC] Blatant Cheater§r §7a long reason", "Xadia", "§6Sniper§r §7seen twice", "Urchin", "§eCaution§r §7test", "Coral", "§aFriend");
        else if (step.equals("bw_day")) pv.devTags("Watcher", "§6Sniper§r §7seen twice");
        if (step.contains("day") || wide && !step.contains("total") || pvPartial || step.equals("note_tip")) p = dev.fzkc.fzhud.stats.History.Period.DAILY;
        if (step.endsWith("solo")) m = g.mode(step.contains("day") ? "fours" : "solo");
        if (step.startsWith("flat")) Modules.uiStyle.index = 2;
        if (step.startsWith("terminal")) Modules.uiStyle.index = 3;
        if (step.startsWith("aurora")) Modules.uiStyle.index = 4;
        if (step.contains("size70")) Modules.uiSize.set(70);
        if (step.contains("size130")) Modules.uiSize.set(130);
        if (step.contains("duels")) g = dev.fzkc.fzhud.stats.Game.DUELS;
        if (step.contains("mm")) g = dev.fzkc.fzhud.stats.Game.MURDER;
        switch (step) {
            case "bw_week_history": case "bw_week_old": p = dev.fzkc.fzhud.stats.History.Period.WEEKLY; break;
            case "bw_norecord": p = dev.fzkc.fzhud.stats.History.Period.MONTHLY; break;
            // what a cache without experience and modes gives
            case "bw_nodata": d = dev.fzkc.fzhud.stats.PlayerData.dev(id, PV_SAMPLE, false, lhCounters("bw.star", 99, "bw.w", 120, "bw.l", 310, "bw.fk", 400, "bw.fd", 290)); break;
            case "nick": d = dev.fzkc.fzhud.stats.PlayerData.dev(id, "Nicky", true, lhCounters()); break;
            case "duels_list": list = true; break;
            case "duels_uhc": m = g.mode("uhc"); break;
            case "tnttag": case "tnttag_day": case "size130_tnttag": g = dev.fzkc.fzhud.stats.Game.TNT_TAG; break;
            case "bowspleef": g = dev.fzkc.fzhud.stats.Game.BOW_SPLEEF; break;
            case "classic": Modules.uiStyle.index = 1; break;
            case "right": Modules.uiPosition.index = 2; Modules.uiSize.set(80); break;
            case "biglogo": Modules.uiLogoSize.set(200); break;
            default: break;
        }
        pv.devShow(d, g, m, p, list);
        pv.devHover(step.equals("long_tip") ? "tag" : step.equals("skin_tip") ? "skin" : step.equals("note_tip") ? "note" : null);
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
        boolean ImmGetOpenStatus(com.sun.jna.Pointer himc);
        boolean ImmSetOpenStatus(com.sun.jna.Pointer himc, boolean open);
    }

    /** The test window's IME on/off (Japanese input) state; set it when open is not null. */
    private static String imeOpen(Boolean open) {
        try {
            java.lang.reflect.Field f = org.lwjgl.opengl.Display.class.getDeclaredField("display_impl");
            f.setAccessible(true);
            Object impl = f.get(null);
            java.lang.reflect.Field h = impl.getClass().getDeclaredField("hwnd");
            h.setAccessible(true);
            com.sun.jna.Pointer hwnd = new com.sun.jna.Pointer(h.getLong(impl));
            Imm32 imm = (Imm32) com.sun.jna.Native.loadLibrary("imm32", Imm32.class);
            com.sun.jna.Pointer c = imm.ImmGetContext(hwnd);
            if (c == null) return "no-context";
            try {
                if (open != null) imm.ImmSetOpenStatus(c, open);
                return imm.ImmGetOpenStatus(c) ? "open" : "closed";
            } finally {
                imm.ImmReleaseContext(hwnd, c);
            }
        } catch (Throwable t) {
            return "error " + t;
        }
    }

    /** Puts one key press (down and up) into LWJGL's keyboard queue, as if typed in the test window. */
    private static void pressKey(int key, char ch) {
        try {
            java.lang.reflect.Field f = org.lwjgl.input.Keyboard.class.getDeclaredField("readBuffer");
            f.setAccessible(true);
            java.nio.ByteBuffer b = (java.nio.ByteBuffer) f.get(null);
            b.compact();
            long t = System.nanoTime();
            b.putInt(key).put((byte) 1).putInt(ch).putLong(t).put((byte) 0);
            b.putInt(key).put((byte) 0).putInt(0).putLong(t + 1000).put((byte) 0);
            b.flip();
        } catch (Throwable e) {
            LOG.error("romaji pressKey", e);
        }
    }

    private static String sentTail(Minecraft mc) {
        java.util.List<String> s = mc.ingameGUI.getChatGUI().getSentMessages();
        return s.isEmpty() ? "(none)" : s.get(s.size() - 1);
    }

    /** Hypixel-style chat lines from other players (ranks, colours, party / guild / DM / Bed Wars / team prefixes). */
    private static final String[] ROMAJI_IN = {
            "§b[MVP§c+§b] Taro§f: konnitiha",
            "§7Hanako§7: arigatou!",
            "§9Party §8> §a[VIP] Ken§f: bed mamotte",
            "§2Guild > §6Yuki §2[Officer]§f: otukare",
            "§dFrom §a[VIP] Sora§7: ima doko?",
            "§7[1✫] §a[VIP] Riku§f: yabai w",
            "§c[RED] §6[MVP§a++§6] Mei§f: ore no bed kowasareta",
            "§6[SHOUT] §9[BLUE] §bKai§f: Hayaku kite",
            "§b[MVP§c+§b] Taro§f: deeple nisuruto nihongo no yatu tukaenaippoi",
            "§a[VIP] Bob§f: where are you guys",
    };

    /** One line as the server would send it (through the real packet handler, so every chat feature sees it). */
    private static void serverChat(Minecraft mc, net.minecraft.util.IChatComponent c) {
        mc.getNetHandler().handleChat(new net.minecraft.network.play.server.S02PacketChat(c, (byte) 0));
    }

    private static void romajiInLines(Minecraft mc) {
        for (String s : ROMAJI_IN) serverChat(mc, new net.minecraft.util.ChatComponentText(s));
        // the way Hypixel often sends it: name with a hover in its own piece, the message in another
        serverChat(mc, net.minecraft.util.IChatComponent.Serializer.jsonToComponent("{\"text\":\"\",\"extra\":["
                + "{\"text\":\"[MVP+] Alex\",\"color\":\"aqua\",\"hoverEvent\":{\"action\":\"show_text\",\"value\":\"Alex\"}},"
                + "{\"text\":\": \",\"color\":\"white\"},{\"text\":\"tasukete kure\",\"color\":\"white\"}]}"));
    }

    @SuppressWarnings("unchecked")
    private static void logChat(Minecraft mc, String label) {
        try {
            java.lang.reflect.Field f = null;
            for (String n : new String[]{"chatLines", "field_146252_h"}) {
                try { f = net.minecraft.client.gui.GuiNewChat.class.getDeclaredField(n); break; } catch (NoSuchFieldException ignored) { }
            }
            f.setAccessible(true);
            java.util.List<net.minecraft.client.gui.ChatLine> lines = (java.util.List<net.minecraft.client.gui.ChatLine>) f.get(mc.ingameGUI.getChatGUI());
            for (int i = lines.size() - 1; i >= 0; i--) {
                LOG.info(label + " | " + net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(lines.get(i).getChatComponent().getUnformattedText()));
            }
        } catch (Throwable e) {
            LOG.error("logChat", e);
        }
    }

    /**
     * Other people's romaji shown as Japanese, with the translator on: Google ([訳] buttons), then DeepL with a key
     * that does not work (automatic translation): the romaji lines are converted both times, the English line is
     * translated by Google with a red line saying why DeepL was not used.
     */
    private void romajiIn(Minecraft mc, int w) {
        if (w == 40) {
            Modules.chat.enabled = Modules.translate.enabled = true;
            Modules.romajiOn.value = true;
            Modules.romajiIncoming.value = true;
            Modules.romajiKanji.value = true;
            Modules.translatorOn.value = true;
            Modules.trTarget.index = 0;
            Modules.trMode.index = 0;
            Modules.trProvider.index = 0;
            romajiInLines(mc);
        }
        if (w == 130) { logChat(mc, "google"); shot(mc, "romajiin_google"); }
        if (w == 140) {
            mc.ingameGUI.getChatGUI().clearChatMessages();
            Modules.trProvider.index = 1;
            Modules.trDeeplKey.value = "00000000-0000-0000-0000-000000000000:fx";   // made up: DeepL answers 403
            Modules.trMode.index = 1;
            romajiInLines(mc);
        }
        if (w == 330) {
            logChat(mc, "deepl");
            LOG.info("deepl problem: " + dev.fzkc.fzhud.chat.Translator.deeplProblem);
            shot(mc, "romajiin_deepl");
        }
        if (w == 345) { LOG.info("romajiin done"); mc.shutdown(); }
    }

    /**
     * Romaji conversion: the chat opens in direct input (IME closed), the preview shows the Japanese, Enter sends it
     * (kanji cached, and Enter before Google answered), and the separate input box path (sendConverted) converts too.
     */
    private void romaji(Minecraft mc, int w) {
        if (w == 20) {
            Modules.chat.enabled = Modules.translate.enabled = true;
            Modules.romajiOn.value = true;
            Modules.romajiKanji.value = true;
            Modules.romajiAscii.value = true;
            LOG.info("romaji ime before (set open): " + imeOpen(true));
        }
        if (w == 40) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat());
        if (w == 50) LOG.info("romaji ime in chat: " + imeOpen(null));
        if (w == 52) LOG.info("romaji ime switched on by hand (like Hankaku/Zenkaku): " + imeOpen(true));
        if (w == 55) {
            net.minecraft.client.gui.GuiTextField tf = dev.fzkc.fzhud.chat.JapaneseInput.chatField((net.minecraft.client.gui.GuiChat) mc.currentScreen);
            tf.setText("arigatou");
        }
        if (w == 95) shot(mc, "romaji_preview_arigatou");
        if (w == 100) pressKey(org.lwjgl.input.Keyboard.KEY_RETURN, '\r');
        if (w == 110) LOG.info("romaji sent 1 (cached, Enter): " + sentTail(mc) + " screen=" + mc.currentScreen);
        // Enter right away, before Google answered: held back, then the kanji (or hiragana after 2 s)
        if (w == 120) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat());
        if (w == 125) {
            net.minecraft.client.gui.GuiTextField tf = dev.fzkc.fzhud.chat.JapaneseInput.chatField((net.minecraft.client.gui.GuiChat) mc.currentScreen);
            LOG.info("romaji ime on the next chat open (want closed): " + imeOpen(null));
            tf.setText("konnichiha");
            pressKey(org.lwjgl.input.Keyboard.KEY_RETURN, '\r');
        }
        if (w == 127) LOG.info("romaji 2 right after Enter: last=" + sentTail(mc) + " screen=" + mc.currentScreen);
        if (w == 180) LOG.info("romaji sent 2 (Enter before Google): " + sentTail(mc) + " screen=" + mc.currentScreen);
        // the separate input box path
        if (w == 190) dev.fzkc.fzhud.chat.Romaji.sendConverted("otsukaresama");
        if (w == 250) LOG.info("romaji sent 3 (input box, kanji): " + sentTail(mc));
        if (w == 255) { Modules.romajiKanji.value = false; dev.fzkc.fzhud.chat.Romaji.sendConverted("wakatta"); }
        if (w == 258) LOG.info("romaji sent 4 (input box, kana only): " + sentTail(mc));
        if (w == 260) dev.fzkc.fzhud.chat.Romaji.sendConverted("gg");
        if (w == 262) LOG.info("romaji sent 5 (english stays): " + sentTail(mc));
        if (w == 265) { Modules.romajiKanji.value = true; mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat()); }
        if (w == 270) LOG.info("romaji ime set on in chat: " + imeOpen(true));
        if (w == 272) mc.displayGuiScreen(null);
        if (w == 275) { Modules.romajiAscii.value = false; mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat()); }
        if (w == 285) LOG.info("romaji ime with the option off (want open, as before): " + imeOpen(null));
        if (w == 288) Modules.romajiAscii.value = true;
        if (w == 290) shot(mc, "romaji_chat_result");
        if (w == 300) { mc.displayGuiScreen(null); LOG.info("romaji done"); mc.shutdown(); }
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

    /** Chat size from the Chat module: vanilla size, then small and wide, then big; closed and open. */
    private void chatSize(Minecraft mc, int w) {
        if (w == 40) for (int i = 0; i < 40; i++) mc.ingameGUI.getChatGUI().printChatMessage(new net.minecraft.util.ChatComponentText("Line " + i + " - a long chat message to see where the chat box wraps its text"));
        if (w == 60) shot(mc, "chat_vanilla");
        if (w == 70) { Modules.chatSize.value = true; Modules.chatScale.set(60); Modules.chatWidth.set(480); Modules.chatHeightClosed.set(60); }
        if (w == 90) shot(mc, "chat_small");
        if (w == 100) { Modules.chatScale.set(150); Modules.chatWidth.set(200); Modules.chatHeightOpen.set(300); }
        if (w == 110) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat());
        if (w == 130) shot(mc, "chat_big_open");
        if (w == 140) { mc.displayGuiScreen(null); Modules.chatCustom.value = false; }
        if (w == 160) shot(mc, "chat_big_vanillalook");
        if (w == 170) { LOG.info("chatsize done scale=" + mc.ingameGUI.getChatGUI().getChatScale() + " width=" + mc.ingameGUI.getChatGUI().getChatWidth()); Modules.chatSize.value = false; Modules.chatCustom.value = true; mc.shutdown(); }
    }

    // ---- Bed Wars HUDs: a fake Bed Wars sidebar, generator stands like Hypixel's and the team's chat lines

    private final java.util.List<net.minecraft.entity.item.EntityArmorStand> spawnTexts = new java.util.ArrayList<>();
    private final int[] spawnSecs = {17, 42};

    private static net.minecraft.entity.item.EntityArmorStand stand(Minecraft mc, int id, double x, double y, double z, String name, ItemStack head) {
        net.minecraft.entity.item.EntityArmorStand s = new net.minecraft.entity.item.EntityArmorStand(mc.theWorld, x, y, z);
        s.setInvisible(true);
        if (name != null) {
            s.setCustomNameTag(name);
            s.setAlwaysRenderNameTag(true);
        }
        if (head != null) s.setCurrentItemOrArmor(4, head);
        mc.theWorld.addEntityToWorld(id, s);
        return s;
    }

    /** One generator as Hypixel builds it: a block on a stand's head, then "Tier", the name and "Spawns in" above. */
    private void generator(Minecraft mc, int id, double x, double y, double z, String tier, String name, int kind, ItemStack head) {
        stand(mc, id, x, y, z, null, head);
        stand(mc, id - 1, x, y + 2.3, z, tier, null);
        stand(mc, id - 2, x, y + 2.0, z, name, null);
        spawnTexts.add(stand(mc, id - 3, x, y + 1.7, z, spawnText(spawnSecs[kind]), null));
    }

    private static String spawnText(int secs) {
        return "§eSpawns in §c" + secs + " §e" + (secs == 1 ? "second" : "seconds");
    }

    /** A chat line as if the server sent it (so every chat handler sees it). */
    private static void serverChat(Minecraft mc, String text) {
        mc.getNetHandler().handleChat(new net.minecraft.network.play.server.S02PacketChat(new net.minecraft.util.ChatComponentText(text), (byte) 0));
    }

    private static void sidebar(Minecraft mc, String... lines) {
        net.minecraft.scoreboard.Scoreboard sb = mc.theWorld.getScoreboard();
        net.minecraft.scoreboard.ScoreObjective old = sb.getObjective("fzbwtest");
        if (old != null) sb.removeObjective(old);
        net.minecraft.scoreboard.ScoreObjective o = sb.addScoreObjective("fzbwtest", net.minecraft.scoreboard.IScoreObjectiveCriteria.DUMMY);
        o.setDisplayName("§e§lBED WARS");
        sb.setObjectiveInDisplaySlot(1, o);
        for (int i = 0; i < lines.length; i++) sb.getValueFromObjective(lines[i], o).setScorePoints(lines.length - i);
    }

    private static final String[] BW_LINES_END = {"  ", "§cR §fRed: §a✔ §7YOU", "§9B §fBlue: §a✔", "   ", "§ewww.hypixel.net"};

    private static String[] bwLines(String tierLine) {
        String[] out = new String[3 + BW_LINES_END.length];
        out[0] = "§7 11/30/26 §8m12A";
        out[1] = " ";
        out[2] = tierLine;
        System.arraycopy(BW_LINES_END, 0, out, 3, BW_LINES_END.length);
        return out;
    }

    private static int langBefore = -1;
    private int cosCapeBefore = -1;
    private boolean cosOnBefore;
    private int cosStyleBefore = -1;

    /**
     * -Dfzclient.uitest=coslink: the Cosmetics page while this account is not linked to Discord (the test game uses an
     * offline account, which can never be linked): the notice in Japanese, then English, then the grey "not known yet"
     * notice and the light style, plus a check of the link state rules (Cosmetics.linkSelfTest). A cape is picked for
     * the preview and put back (with the language and style) before the game closes.
     */
    private void cosLink(Minecraft mc, int t) {
        if (t == 150) {
            cosCapeBefore = Modules.cosCape.index;
            cosOnBefore = Modules.cosmetics.enabled;
            Modules.cosmetics.enabled = true;
            Modules.cosCape.index = 2;
            langBefore = Modules.langChoice.index;
            Modules.langChoice.index = 0;
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.CosmeticsScreen(null));
        }
        if (t == 200) {
            dev.fzkc.fzhud.cosmetic.Cosmetics.setLinked(true);   // an offline account stays "not linked" whatever is said
            LOG.info("coslink state=" + dev.fzkc.fzhud.cosmetic.Cosmetics.linkState() + " allowed=" + dev.fzkc.fzhud.cosmetic.Cosmetics.allowed()
                    + " picked=" + dev.fzkc.fzhud.cosmetic.Cosmetics.mine().cape + " worn=" + dev.fzkc.fzhud.cosmetic.Cosmetics.worn().toJson()
                    + " screen=" + (mc.currentScreen == null ? "none" : mc.currentScreen.getClass().getSimpleName()));
            LOG.info("coslink selftest=" + dev.fzkc.fzhud.cosmetic.Cosmetics.linkSelfTest() + " (want 0 2 2 1r 1 0 2) after state=" + dev.fzkc.fzhud.cosmetic.Cosmetics.linkState());
            shot(mc, "coslink_ja");
        }
        if (t == 210) Modules.langChoice.index = 1;
        if (t == 240) shot(mc, "coslink_en");
        // the page while the link is not known yet (grey), then not linked in the light style
        if (t == 250) dev.fzkc.fzhud.gui.CosmeticsScreen.devLink(dev.fzkc.fzhud.cosmetic.Cosmetics.LINK_UNKNOWN);
        if (t == 280) shot(mc, "coslink_unknown_en");
        if (t == 290) {
            cosStyleBefore = Modules.uiStyle.index;
            Modules.uiStyle.index = 2;
            Modules.langChoice.index = 0;
            dev.fzkc.fzhud.gui.CosmeticsScreen.devLink(dev.fzkc.fzhud.cosmetic.Cosmetics.LINK_NO);
        }
        if (t == 320) shot(mc, "coslink_light_ja");
        if (t == 330) {
            dev.fzkc.fzhud.gui.CosmeticsScreen.devLink(-1);
            if (cosStyleBefore >= 0) Modules.uiStyle.index = cosStyleBefore;
            restoreLang();
            Modules.cosCape.index = cosCapeBefore;
            Modules.cosmetics.enabled = cosOnBefore;
            mc.displayGuiScreen(null);
            LOG.info("coslink done");
            mc.shutdown();
        }
    }

    /** -Dfzclient.testlang=ja / en: that language for the check (the old one is put back before the game closes). */
    private static void testLang() {
        String l = System.getProperty("fzclient.testlang");
        if (l == null) return;
        langBefore = Modules.langChoice.index;
        Modules.langChoice.index = "en".equals(l) ? 1 : 0;
    }

    private static void restoreLang() {
        if (langBefore >= 0) Modules.langChoice.index = langBefore;
    }

    /** -Dfzclient.uitest=bwhud (add -Dfzclient.testlang=ja or en): Generator Timer and Team Upgrades. */
    private void bwHud(Minecraft mc, int w) {
        dev.fzkc.fzhud.hud.HudElement gen = null, team = null;
        for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) {
            if (e.id.equals("gentimer")) gen = e;
            if (e.id.equals("teamupgrades")) team = e;
        }
        if (w == 30) {
            testLang();
            saveHud();
            gen.enabled = true;
            team.enabled = true;
            gen.scaleSetting.set(1.5);
            team.scaleSetting.set(1.5);
            team.relY = 0.25f;
            mc.thePlayer.rotationPitch = 0;
            mc.thePlayer.rotationYaw = 0;   // looking +Z
            mc.gameSettings.thirdPersonView = 0;
        }
        if (w == 40) {
            LOG.info("bwhud before sidebar inGame=" + dev.fzkc.fzhud.feature.BedwarsInfo.inGame());
            sidebar(mc, bwLines("§fDiamond II i🎂n §a4:59"));
            double x = mc.thePlayer.posX, y = mc.thePlayer.posY, z = mc.thePlayer.posZ;
            generator(mc, -90001, x - 2.5, y, z + 6, "§eTier §cI", "§b§lDiamond", 0, new ItemStack(Blocks.diamond_block));
            generator(mc, -90011, x + 2.5, y, z + 6, "§eTier §cI", "§2§lEmerald", 1, new ItemStack(Blocks.emerald_block));
        }
        if (w > 40 && w % 20 == 0 && !spawnTexts.isEmpty()) {
            for (int k = 0; k < 2; k++) {
                spawnSecs[k] = spawnSecs[k] <= 1 ? (k == 0 ? 30 : 65) : spawnSecs[k] - 1;
                spawnTexts.get(k).setCustomNameTag(spawnText(spawnSecs[k]));
            }
        }
        if (w == 60) {
            LOG.info("bwhud inGame=" + dev.fzkc.fzhud.feature.BedwarsInfo.inGame());
            serverChat(mc, "§aYou purchased §6Wool");   // the item shop: not a team upgrade
            serverChat(mc, "§aFuzuki_flan17 purchased §6Sharpened Swords");
            serverChat(mc, "§aBuddy_2 purchased §6Reinforced Armor I");
            serverChat(mc, "§aBuddy_2 purchased §6Reinforced Armor II");
            serverChat(mc, "§aFuzuki_flan17 purchased §6Golden Forge");
            serverChat(mc, "§aFuzuki_flan17 purchased §6Maniac Miner I");
            serverChat(mc, "§aFuzuki_flan17 purchased §6Alarm Trap");
            serverChat(mc, "§aYou purchased §6Alarm Trap");   // the buyer's own line for the same trap: counts once
            LOG.info("bwhud traps after echo=" + dev.fzkc.fzhud.feature.BedwarsInfo.traps);
            serverChat(mc, "§aBuddy_2 purchased §6Miner Fatigue Trap");
            serverChat(mc, "§a[MVP+] Buddy_2 purchased §6It's a trap!");
            serverChat(mc, "Buddy_2: I purchased Heal Pool lol");   // someone talking: not a purchase
        }
        if (w == 100) {
            dev.fzkc.fzhud.feature.BedwarsInfo.Gen d = dev.fzkc.fzhud.feature.BedwarsInfo.GENS[0], e = dev.fzkc.fzhud.feature.BedwarsInfo.GENS[1];
            LOG.info("bwhud gens diamond tier=" + d.tier + " left=" + d.secondsLeft() + " next=" + d.nextTier + "@" + d.nextTierSeconds()
                    + " emerald tier=" + e.tier + " left=" + e.secondsLeft() + " next=" + e.nextTier + "@" + e.nextTierSeconds());
            LOG.info("bwhud upgrades=" + java.util.Arrays.toString(dev.fzkc.fzhud.feature.BedwarsInfo.upgrades) + " traps=" + dev.fzkc.fzhud.feature.BedwarsInfo.traps);
            for (net.minecraft.entity.Entity en : mc.theWorld.loadedEntityList) {
                if (!(en instanceof net.minecraft.entity.item.EntityArmorStand)) continue;
                boolean inChunk = false;
                for (Object l : mc.theWorld.getChunkFromChunkCoords(en.chunkCoordX, en.chunkCoordZ).getEntityLists()) inChunk |= ((java.util.Collection<?>) l).contains(en);
                LOG.info("bwhud stand " + en.getEntityId() + " at " + en.posX + "," + en.posY + "," + en.posZ + " " + en.getCustomNameTag() + " inChunk=" + inChunk + " dead=" + en.isDead);
            }
            shot(mc, "bw_hud");
        }
        if (w == 110) {
            // the trap goes off: Hypixel's title (subtitle first), and a chat line - together they count once
            mc.ingameGUI.displayTitle(null, "§fYour Alarm Trap was set off!", -1, -1, -1);
            mc.ingameGUI.displayTitle("§c§lTRAP TRIGGERED!", null, -1, -1, -1);
            serverChat(mc, "§c§lYour Alarm Trap was set off!");
            // the next diamond tier came: the sidebar moves on to the emeralds, the stands say Tier II
            sidebar(mc, bwLines("§fEmerald II in §a5:59"));
            for (net.minecraft.entity.Entity en : mc.theWorld.loadedEntityList) {
                if (en.getEntityId() == -90002) en.setCustomNameTag("§eTier §cII");
            }
        }
        if (w == 150) {
            LOG.info("bwhud after trap traps=" + dev.fzkc.fzhud.feature.BedwarsInfo.traps + " diamond tier=" + dev.fzkc.fzhud.feature.BedwarsInfo.GENS[0].tier
                    + " next=" + dev.fzkc.fzhud.feature.BedwarsInfo.GENS[0].nextTier + " emerald next=" + dev.fzkc.fzhud.feature.BedwarsInfo.GENS[1].nextTier
                    + "@" + dev.fzkc.fzhud.feature.BedwarsInfo.GENS[1].nextTierSeconds());
            shot(mc, "bw_hud_after");
        }
        if (w == 155) {
            // two more traps: the queue holds 3, so the oldest one goes
            serverChat(mc, "§aBuddy_2 purchased §6Counter-Offensive Trap");
            serverChat(mc, "§aFuzuki_flan17 purchased §6Alarm Trap");
            LOG.info("bwhud traps after 4th=" + dev.fzkc.fzhud.feature.BedwarsInfo.traps);
        }
        if (w == 160) {
            // a new game: everything starts over
            serverChat(mc, "§f§l    Protect your bed and destroy the enemy beds.");
            LOG.info("bwhud after new game upgrades=" + java.util.Arrays.toString(dev.fzkc.fzhud.feature.BedwarsInfo.upgrades) + " traps=" + dev.fzkc.fzhud.feature.BedwarsInfo.traps);
        }
        if (w == 170) { LOG.info("bwhud done"); restoreLang(); restoreHud(); mc.shutdown(); }
    }

    // ---- HUD editor: R twice, arrow keys, snapping to other elements; then /fz help, /fz hud, /fz

    private dev.fzkc.fzhud.gui.EditScreen editor2;
    /** Every element's on/off, place and size before the check (put back before the game closes). */
    private final java.util.Map<dev.fzkc.fzhud.hud.HudElement, float[]> hudBefore = new java.util.HashMap<>();

    private static dev.fzkc.fzhud.hud.HudElement hud(String id) {
        for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) if (e.id.equals(id)) return e;
        return null;
    }

    private void saveHud() {
        for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) {
            hudBefore.put(e, new float[]{e.enabled ? 1 : 0, e.relX, e.relY, e.anchor, e.scale()});
        }
    }

    private void restoreHud() {
        for (java.util.Map.Entry<dev.fzkc.fzhud.hud.HudElement, float[]> en : hudBefore.entrySet()) {
            float[] v = en.getValue();
            dev.fzkc.fzhud.hud.HudElement e = en.getKey();
            e.enabled = v[0] > 0;
            e.relX = v[1];
            e.relY = v[2];
            e.anchor = (int) v[3];
            e.scaleSetting.set(v[4]);
        }
    }

    private static String pos(dev.fzkc.fzhud.hud.HudElement e, net.minecraft.client.gui.GuiScreen s) {
        return e.id + "@" + e.screenX(s.width) + "," + e.screenY(s.height) + " size " + e.scaledW() + "x" + e.scaledH();
    }

    private float[] fpsDefault;

    private void hudEdit2(Minecraft mc, int w) {
        dev.fzkc.fzhud.hud.HudElement fps = hud("fps"), ping = hud("ping"), gen = hud("gentimer");
        try {
            if (w == 30) {
                testLang();
                saveHud();
                // only three elements, so the snaps checked below are the ones meant
                for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) e.enabled = false;
                fps.enabled = ping.enabled = gen.enabled = true;
                fps.scaleSetting.reset();
                ping.scaleSetting.reset();
                LOG.info("hudedit2 width （=" + dev.fzkc.fzhud.render.R.width("（") + " 罠=" + dev.fzkc.fzhud.render.R.width("罠")
                        + " both=" + dev.fzkc.fzhud.render.R.width("罠（3/3）"));
            }
            if (w == 40) mc.displayGuiScreen(editor2 = new dev.fzkc.fzhud.gui.EditScreen(null));
            if (w == 50) {
                int sw = editor2.width, sh = editor2.height;
                fps.setScreenPos(sw * 0.30f, sh * 0.35f, sw, sh);
                ping.setScreenPos(sw * 0.55f, sh * 0.60f, sw, sh);
                // pick fps with a click, then 3 x right and 1 x Shift + down: +3, +10
                float x = fps.screenX(sw), y = fps.screenY(sh);
                editor2.testPress((int) (x + 5), (int) (y + 5));
                editor2.testRelease((int) (x + 5), (int) (y + 5));
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_RIGHT);
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_RIGHT);
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_RIGHT);
                dev.fzkc.fzhud.gui.EditScreen.testShift = true;
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_DOWN);
                dev.fzkc.fzhud.gui.EditScreen.testShift = false;
                LOG.info("hudedit2 nudge selected=" + (editor2.testSelected() == null ? null : editor2.testSelected().id)
                        + " moved by " + (fps.screenX(sw) - x) + "," + (fps.screenY(sh) - y));
            }
            if (w == 60) {
                // drag ping so its left edge is 2 px right of fps's and 30 px under it: it snaps onto fps's edge
                int sw = editor2.width, sh = editor2.height;
                // switched off elements can be clicked too (to switch them on): a spot where ping is the one on top
                float[][] spots = {{0.55f, 0.60f}, {0.45f, 0.75f}, {0.20f, 0.70f}, {0.70f, 0.40f}, {0.35f, 0.85f}};
                for (float[] spot : spots) {
                    ping.setScreenPos(sw * spot[0], sh * spot[1], sw, sh);
                    editor2.testPress((int) (ping.screenX(sw) + 6), (int) (ping.screenY(sh) + 6));
                    if (editor2.testSelected() == ping) break;
                    editor2.testRelease(0, 0);
                }
                LOG.info("hudedit2 grabbed=" + (editor2.testSelected() == null ? null : editor2.testSelected().id));
                int toX = (int) (fps.screenX(sw) + 2 + 6), toY = (int) (fps.screenY(sh) + fps.scaledH() + 30 + 6);
                editor2.testMove(toX - 20, toY - 10);
                editor2.testMove(toX, toY);
                LOG.info("hudedit2 drag " + pos(fps, editor2) + " / " + pos(ping, editor2) + " snappedX=" + (ping.screenX(sw) == fps.screenX(sw)));
            }
            if (w == 70) shot(mc, "hudedit_snap");
            if (w == 72) {
                editor2.testRelease(0, 0);
                // R once: the hint, nothing reset yet
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_R);
                LOG.info("hudedit2 after one R: " + pos(fps, editor2));
            }
            if (w == 80) shot(mc, "hudedit_reset_hint");
            if (w == 82) {
                // another key cancels; then R, R resets
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_A);
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_R);
                float before = fps.relX;
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_A);
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_R);
                LOG.info("hudedit2 R, A, R: still not reset=" + (fps.relX == before) + " " + pos(fps, editor2));
                editor2.testKey(org.lwjgl.input.Keyboard.KEY_R);
                LOG.info("hudedit2 R twice: reset=" + (fps.relX == fps.defX && fps.relY == fps.defY) + " " + pos(fps, editor2));
            }
            if (w == 88) shot(mc, "hudedit_reset_done");
            if (w == 95) mc.displayGuiScreen(null);
            if (w == 100) {
                for (int i = 0; i < 12; i++) mc.ingameGUI.getChatGUI().printChatMessage(new net.minecraft.util.ChatComponentText(""));
                net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fz help");
            }
            if (w == 105) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat());
            if (w == 120) shot(mc, "fz_help");
            if (w == 125) {
                mc.displayGuiScreen(null);
                net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fz hud");
            }
            if (w == 135) LOG.info("hudedit2 /fz hud -> " + (mc.currentScreen == null ? null : mc.currentScreen.getClass().getSimpleName()));
            if (w == 140) {
                mc.displayGuiScreen(null);
                net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fz");
            }
            if (w == 150) {
                LOG.info("hudedit2 /fz -> " + (mc.currentScreen == null ? null : mc.currentScreen.getClass().getSimpleName()));
                LOG.info("hudedit2 /fz is FzClient's: " + (net.minecraftforge.client.ClientCommandHandler.instance.getCommands().get("fz") instanceof dev.fzkc.fzhud.feature.FzCommand));
            }
            if (w == 165) shot(mc, "fz_menu");
            if (w == 170) {
                mc.displayGuiScreen(null);
                restoreHud();
                restoreLang();
                LOG.info("hudedit2 done");
                mc.shutdown();
            }
        } catch (java.io.IOException e) {
            LOG.error("hudedit2", e);
        }
    }

    /**
     * -Dfzclient.uitest=fixes (add -Dfzclient.testlang=en): FzClient's key names in the Controls, the Toggle Sneak
     * and Fullbright settings, and the Overlay's "tab columns" page.
     */
    private void fixes(Minecraft mc, int w) {
        if (w == 30) {
            testLang();
            StringBuilder sb = new StringBuilder();
            for (KeyBinding kb : mc.gameSettings.keyBindings) {
                if ("FzClient".equals(kb.getKeyCategory())) sb.append(" [").append(dev.fzkc.fzhud.gui.KeyBindScreen.keyName(kb)).append(']');
            }
            LOG.info("fixes key names:" + sb);
            StringBuilder fb = new StringBuilder();
            for (dev.fzkc.fzhud.config.Setting s : Modules.fullbright.settings) fb.append(" [").append(s.key).append('=').append(dev.fzkc.fzhud.util.Lang.t(s.label)).append(']');
            LOG.info("fixes fullbright settings:" + fb);
        }
        if (w == 45) {
            // how far drawing moves the pen compared with the measured width ("（" looked cut off in this game)
            net.minecraft.client.gui.FontRenderer fr = mc.fontRendererObj;
            for (String s : new String[]{"A(B", "A（B", "A）B", "A「B", "A罠B"}) {
                int end = fr.drawString(s, 0, 0, 0x00FFFFFF, false);
                LOG.info("fixes font '" + s + "' width=" + fr.getStringWidth(s) + " drawnTo=" + end + " unicode=" + fr.getUnicodeFlag());
            }
        }
        if (w == 40) {
            dev.fzkc.fzhud.gui.KeyBindScreen k = new dev.fzkc.fzhud.gui.KeyBindScreen(null);
            mc.displayGuiScreen(k);
            k.devScrollTo("FzClient");
        }
        if (w == 60) shot(mc, "fix_controls");
        if (w == 65) mc.displayGuiScreen(dev.fzkc.fzhud.gui.SettingsScreen.devOpen("togglesprint", null));
        if (w == 85) shot(mc, "fix_togglesneak");
        if (w == 90) mc.displayGuiScreen(dev.fzkc.fzhud.gui.SettingsScreen.devOpen("fullbright", null));
        if (w == 110) shot(mc, "fix_fullbright");
        if (w == 115) {
            dev.fzkc.fzhud.gui.SettingsScreen s = dev.fzkc.fzhud.gui.SettingsScreen.devOpen("playerstats", null);
            mc.displayGuiScreen(s);
            s.devPage(1);
        }
        if (w == 135) shot(mc, "fix_tabcolumns");
        if (w == 140) { mc.displayGuiScreen(null); restoreLang(); LOG.info("fixes done"); mc.shutdown(); }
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
        if (w == 20) dev.fzkc.fzhud.integration.DiscordVoice.devWant = true;   // as if the launcher showed Discord VC
        // the mute key twice (on, then off) and the deafen key once: the fake Discord logs what it was asked to set
        if (w == 200 || w == 260) dev.fzkc.fzhud.integration.DiscordVoice.toggle("mute");
        if (w == 320) dev.fzkc.fzhud.integration.DiscordVoice.toggle("deaf");
        if (w % 40 == 0) {
            StringBuilder sb = new StringBuilder();
            for (dev.fzkc.fzhud.integration.DiscordVoice.Member m : dev.fzkc.fzhud.integration.DiscordVoice.snapshot()) sb.append(m.name).append(' ');
            LOG.info("vc channel=" + dev.fzkc.fzhud.integration.DiscordVoice.channel() + " members=[" + sb.toString().trim() + "]");
        }
        if (w == 1000) mc.shutdown();
    }

    /** The Esc menu's FzClient panel in the glass, neo-brutal and terminal looks, then the gallery (tiles, one large). */
    private static int pauseStyle = -1;

    private static void pause(Minecraft mc, int w) {
        if (w == 40) pauseStyle = Modules.uiStyle.index;
        if (w == 60 || w == 100 || w == 140) {
            Modules.uiStyle.index = w == 60 ? 0 : w == 100 ? 2 : 3;
            mc.displayGuiScreen(new net.minecraft.client.gui.GuiIngameMenu());
        }
        if (w == 85) shot(mc, "pause_glass");
        if (w == 125) shot(mc, "pause_brutal");
        if (w == 165) shot(mc, "pause_terminal");
        if (w == 170) {
            Modules.uiStyle.index = pauseStyle;
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.GalleryScreen(null, null));
        }
        if (w == 200) shot(mc, "pause_gallery");
        if (w == 205) {
            java.io.File[] all = dev.fzkc.fzhud.gui.Shots.all();
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.GalleryScreen(null, all.length > 3 ? all[3] : null));
        }
        if (w == 250) shot(mc, "pause_gallery_big");
        if (w == 260) mc.shutdown();
    }

    static void shot(Minecraft mc, String name) {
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

    // ---------------------------------------------------------------- levelhead

    private final java.util.List<net.minecraft.client.entity.EntityOtherPlayerMP> lhPlayers = new java.util.ArrayList<>();
    private boolean lhOldStats, lhOldTags, lhOldOn, lhOldSelf, lhOldCheat, lhOldCheatTag, lhOldNet;
    private net.minecraft.scoreboard.ScoreObjective lhObjective;

    private static java.util.Map<String, Long> lhCounters(Object... kv) {
        java.util.Map<String, Long> m = new java.util.HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], ((Number) kv[i + 1]).longValue());
        return m;
    }

    private static void lhExpect(String what, String got, String want) {
        boolean ok = want.equals(got);
        LOG.info((ok ? "PASS " : "FAIL ") + "levelhead " + what + " -> '" + got + "' want '" + want + "'");
    }

    private void lhAll(String what, String... want) {
        for (int i = 0; i < lhPlayers.size(); i++) {
            lhExpect(what + " " + lhPlayers.get(i).getName(), dev.fzkc.fzhud.feature.Levelhead.devText(lhPlayers.get(i)), want[i]);
        }
    }

    private static void lhLocate(dev.fzkc.fzhud.stats.Game g, boolean lobby, String mode) {
        dev.fzkc.fzhud.stats.Stats.current = g;
        dev.fzkc.fzhud.stats.Stats.lobby = lobby;
        dev.fzkc.fzhud.stats.Stats.inLobby = lobby;
        dev.fzkc.fzhud.stats.Stats.located = true;
        dev.fzkc.fzhud.stats.Stats.replay = false;
        dev.fzkc.fzhud.stats.Stats.mode = g == null || lobby || mode == null ? null : g.mode(mode);
    }

    /** Duels titles from wins (research table), then the nametag line with made-up players in each place. */
    private void levelhead(Minecraft mc, int w) {
        final int D = dev.fzkc.fzhud.stats.DuelsTitle.DEFAULT, H = dev.fzkc.fzhud.stats.DuelsTitle.HALF,
                O = dev.fzkc.fzhud.stats.DuelsTitle.OVERALL;
        if (w == 40) {
            Object[][] table = {
                    {0L, D, "", ""}, {49L, D, "Sumo", ""}, {50L, D, "Sumo", "§8Sumo Rookie"}, {60L, D, "Sumo", "§8Sumo Rookie II"},
                    {99L, D, "Sumo", "§8Sumo Rookie V"}, {100L, D, "", "§fIron"}, {249L, D, "UHC", "§fUHC Iron V"},
                    {250L, D, "Classic", "§6Classic Gold"}, {500L, D, "OP", "§3OP Diamond"}, {1450L, D, "Classic", "§2Classic Master III"},
                    {2000L, D, "Sumo", "§4§lSumo Legend"}, {4999L, D, "Sumo", "§4§lSumo Legend V"},
                    {5000L, D, "", "§e§lGrandmaster"}, {14000L, D, "Bow", "§5§lBow Godlike II"},
                    {25000L, D, "", "§b§lCELESTIAL"}, {50000L, D, "", "§d§lDIVINE"}, {100000L, D, "", "§c§lASCENDED"},
                    {110000L, D, "", "§c§lASCENDED II"}, {250000L, D, "", "§c§lASCENDED XVI"},
                    {590000L, D, "", "§c§lASCENDED L"}, {9000000L, D, "", "§c§lASCENDED L"}, {580000L, D, "", "§c§lASCENDED XLIX"},
                    {24L, H, "Boxing", ""}, {25L, H, "Boxing", "§8Boxing Rookie"}, {1000L, H, "Bridge", "§4§lBridge Legend"},
                    {1300L, H, "Bridge", "§4§lBridge Legend II"}, {50000L, H, "Parkour", "§c§lParkour ASCENDED"},
                    {99L, O, "", ""}, {100L, O, "", "§8Rookie"}, {500L, O, "", "§6Gold"}, {700L, O, "", "§6Gold III"},
                    {4210L, O, "", "§4§lLegend"}, {3999L, O, "", "§2Master V"}, {20000L, O, "", "§5§lGodlike"}, {200000L, O, "", "§c§lASCENDED"},
            };
            for (Object[] r : table) {
                lhExpect("title " + r[0] + "/" + r[1] + "/" + r[2],
                        dev.fzkc.fzhud.stats.DuelsTitle.title((Long) r[0], (Integer) r[1], (String) r[2]), (String) r[3]);
            }
            lhOldStats = Modules.stats.enabled;
            lhOldTags = Modules.nametags.enabled;
            lhOldOn = Modules.levelheadMod.enabled;
            lhOldSelf = Modules.levelheadSelf.value;
            lhOldCheat = Modules.cheatOn.value;
            lhOldCheatTag = Modules.cheatNametag.value;
            lhExpect("default on", String.valueOf(Modules.levelheadMod.defaultEnabled), "true");
            lhExpect("default self off", String.valueOf(Modules.levelheadSelf.def), "false");
            lhOldNet = Modules.levelheadNetwork.value;
            lhExpect("default network on", String.valueOf(Modules.levelheadNetwork.def), "true");
            // network level: Hypixel's formula, floored (exp for a full level L = (1250 (L-2) + 10000) (L-1))
            long[][] lv = {{0, 1}, {9999, 1}, {10000, 2}, {22499, 2}, {22500, 3}, {75000, 6}, {249496, 12}, {1000000, 26},
                    {83512499, 255}, {83512500, 256}, {-5, 1}};
            for (long[] r : lv) {
                lhExpect("network level exp " + r[0], String.valueOf((long) Math.floor(dev.fzkc.fzhud.stats.PlayerData.networkLevel(r[0]))), String.valueOf(r[1]));
            }
            // read from a stats answer the way a real one is (Slim keeps plain values of the player object)
            java.util.UUID pid = java.util.UUID.randomUUID();
            String[][] parse = {
                    {"{\"player\":{\"displayname\":\"A\",\"networkExp\":249496,\"stats\":{\"Bedwars\":{\"final_kills_bedwars\":3}}}}", "§bHypixel Level: §e12"},
                    {"{\"player\":{\"displayname\":\"B\",\"networkExp\":8.3512500E7}}", "§bHypixel Level: §e256"},
                    {"{\"player\":{\"displayname\":\"C\",\"networkExp\":0,\"networkLevel\":5}}", "§bHypixel Level: §e6"},
                    // a cache that writes its own computed level there: not added on top again
                    {"{\"player\":{\"displayname\":\"F\",\"networkExp\":1000000,\"networkLevel\":26}}", "§bHypixel Level: §e26"},
                    {"{\"player\":{\"displayname\":\"G\",\"networkExp\":1000000,\"networkLevel\":26.43}}", "§bHypixel Level: §e26"},
                    {"{\"player\":{\"displayname\":\"H\",\"networkExp\":1000000,\"networkLevel\":150.5}}", "§bHypixel Level: §e26"},
                    {"{\"player\":{\"displayname\":\"D\",\"networkExp\":null}}", ""},
                    {"{\"player\":{\"displayname\":\"E\"}}", ""},
            };
            for (String[] r : parse) {
                String got;
                try {
                    got = dev.fzkc.fzhud.feature.Levelhead.network(dev.fzkc.fzhud.stats.PlayerData.devParse(pid, r[0]));
                } catch (Exception ex) {
                    got = "error " + ex;
                }
                lhExpect("parse " + r[0], got, r[1]);
            }
            Modules.levelheadNetwork.value = true;
            Modules.stats.enabled = true;
            Modules.nametags.enabled = false;
            Modules.levelheadMod.enabled = true;
            Modules.levelheadSelf.value = false;
            dev.fzkc.fzhud.stats.StatsApi.devOffline = true;
            dev.fzkc.fzhud.feature.Levelhead.devOn = true;
            mc.gameSettings.thirdPersonView = 0;
            mc.gameSettings.hideGUI = false;
            mc.thePlayer.rotationPitch = 0f;
            // the row stays inside your chunk (made-up players in a neighbouring chunk were not drawn in this world)
            int cx = net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posX) >> 4, cz = net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posZ) >> 4;
            double localZ = mc.thePlayer.posZ - cz * 16;
            double rowZ = localZ < 8 ? Math.min(cz * 16 + 15.5, mc.thePlayer.posZ + 5.0) : Math.max(cz * 16 + 0.5, mc.thePlayer.posZ - 5.0), midX = cx * 16 + 8.0;
            float yaw = (float) Math.toDegrees(Math.atan2(-(midX - mc.thePlayer.posX), rowZ - mc.thePlayer.posZ));
            mc.thePlayer.rotationYaw = yaw;
            mc.thePlayer.rotationYawHead = yaw;
            String[] names = {"StarLow", "StarHigh", "StarZero", "Nicked", "Unknown"};
            java.util.Map<String, Long>[] data = new java.util.Map[]{
                    lhCounters("bw.star", 523, "bw.fk", 1700, "bw.fd", 1000, "duels.w", 4210, "duels@classic.w", 2700, "duels@bridge.w", 1300,
                            "net.exp", 1000000),
                    lhCounters("bw.star", 1203, "duels.w", 25000),   // no network exp from the source
                    lhCounters("bw.star", 0, "duels.w", 150, "duels@classic.w", 30, "net.exp", 10000),
                    null, null};
            for (int i = 0; i < names.length; i++) {
                double x = cx * 16 + 2.8 + i * 2.6, z = rowZ;
                java.util.UUID id = new java.util.UUID(0x1234000000004000L | i, 0x8000000000000000L | (0xABCDL << 16) | i);
                net.minecraft.client.entity.EntityOtherPlayerMP e = new net.minecraft.client.entity.EntityOtherPlayerMP(mc.theWorld,
                        new com.mojang.authlib.GameProfile(id, names[i]));
                e.setPositionAndRotation(x, mc.thePlayer.posY, z, yaw + 180f, 0f);
                e.rotationYawHead = yaw + 180f;
                mc.theWorld.addEntityToWorld(970000 + i, e);
                lhPlayers.add(e);
                LOG.info("levelhead spawn " + names[i] + " dist=" + Math.sqrt(e.getDistanceSqToEntity(mc.thePlayer)) + " chunk=" + e.addedToChunk + " " + e.chunkCoordX + "," + e.chunkCoordY + "," + e.chunkCoordZ + " loaded=" + mc.theWorld.getChunkFromChunkCoords(e.chunkCoordX, e.chunkCoordZ).isLoaded());
                if (i == 3) dev.fzkc.fzhud.stats.StatsApi.devPut(dev.fzkc.fzhud.stats.PlayerData.dev(id, names[i], true, lhCounters()));
                else if (data[i] != null) dev.fzkc.fzhud.stats.StatsApi.devPut(dev.fzkc.fzhud.stats.PlayerData.dev(id, names[i], false, data[i]));
            }
            dev.fzkc.fzhud.stats.StatsApi.devPut(dev.fzkc.fzhud.stats.PlayerData.dev(mc.thePlayer.getUniqueID(), mc.thePlayer.getName(),
                    false, lhCounters("bw.star", 3120, "duels.w", 61000)));
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, false, null);
        }
        if (w == 45) {
            LOG.info("levelhead self uuid version " + mc.thePlayer.getUniqueID().version());
            lhAll("bw game", "§bBed Wars Level: §3[523✫] §7/ §f1.70", "§bBed Wars Level: " + dev.fzkc.fzhud.stats.Game.starText(1203), "§bHypixel Level: §e2", "", "");
            lhExpect("bw star1203 has frame", String.valueOf(dev.fzkc.fzhud.feature.Levelhead.devText(lhPlayers.get(1)).contains("[")), "true");
            lhExpect("self hidden by default", dev.fzkc.fzhud.feature.Levelhead.devText(mc.thePlayer), "");
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, true, null);
            lhAll("bw lobby", "§bBed Wars Level: §3[523✫] §7/ §f1.70", "§bBed Wars Level: " + dev.fzkc.fzhud.stats.Game.starText(1203), "§bHypixel Level: §e2", "", "");
            // the switch off: the old lines (the cached line is rebuilt when the switch changes)
            Modules.levelheadNetwork.value = false;
            lhAll("bw lobby network off", "§bBed Wars Level: §3[523✫] §7/ §f1.70", "§bBed Wars Level: " + dev.fzkc.fzhud.stats.Game.starText(1203), "", "", "");
            Modules.levelheadNetwork.value = true;
            lhAll("bw lobby network on again", "§bBed Wars Level: §3[523✫] §7/ §f1.70", "§bBed Wars Level: " + dev.fzkc.fzhud.stats.Game.starText(1203), "§bHypixel Level: §e2", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, false, null);
        }
        if (w == 60) shot(mc, "levelhead_bw");
        if (w == 62) Modules.nametags.enabled = true;
        if (w == 78) shot(mc, "levelhead_bw_fz");
        if (w == 80) {
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, false, "classic");
            lhAll("duels classic", "§bDuels Title: §4§lClassic Legend II", "§bDuels Title: §5§lGodlike", "§bDuels Title: §8Rookie III", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, false, "bridge");
            lhAll("duels bridge", "§bDuels Title: §4§lBridge Legend II", "§bDuels Title: §5§lGodlike", "§bDuels Title: §8Rookie III", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, false, "tnt");
            lhAll("duels tnt (overall)", "§bDuels Title: §4§lLegend", "§bDuels Title: §5§lGodlike", "§bDuels Title: §8Rookie III", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, true, null);
            lhAll("duels lobby", "§bDuels Title: §4§lLegend", "§bDuels Title: §5§lGodlike", "§bDuels Title: §8Rookie III", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, false, "classic");
        }
        if (w == 96) shot(mc, "levelhead_duels");
        if (w == 98) {
            Modules.nametags.enabled = false;
        }
        if (w == 114) shot(mc, "levelhead_duels_vanilla");
        if (w == 116) {
            Modules.nametags.enabled = true;
            lhLocate(null, false, null);   // SkyWars and games without stats: the network level only
            lhAll("skywars", "§bHypixel Level: §e26", "", "§bHypixel Level: §e2", "", "");
            lhLocate(null, true, null);   // the main lobby
            lhAll("main lobby", "§bHypixel Level: §e26", "", "§bHypixel Level: §e2", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.TNT_TAG, false, null);
            lhAll("tnt tag", "§bHypixel Level: §e26", "", "§bHypixel Level: §e2", "", "");
            Modules.levelheadNetwork.value = false;
            lhAll("tnt tag network off", "", "", "", "", "");
            lhLocate(null, true, null);
            lhAll("main lobby network off", "", "", "", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, false, "classic");
            lhAll("duels classic network off", "§bDuels Title: §4§lClassic Legend II", "§bDuels Title: §5§lGodlike", "§bDuels Title: §8Rookie III", "", "");
            Modules.levelheadNetwork.value = true;
            // a Duels player with no title (overall or the mode's) gets the level too
            java.util.UUID zeroId = lhPlayers.get(2).getUniqueID();
            dev.fzkc.fzhud.stats.StatsApi.devPut(dev.fzkc.fzhud.stats.PlayerData.dev(zeroId, "StarZero", false,
                    lhCounters("bw.star", 0, "net.exp", 10000)));
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, true, null);
            lhAll("duels lobby no title", "§bDuels Title: §4§lLegend", "§bDuels Title: §5§lGodlike", "§bHypixel Level: §e2", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.DUELS, false, "classic");
            lhAll("duels classic no title", "§bDuels Title: §4§lClassic Legend II", "§bDuels Title: §5§lGodlike", "§bHypixel Level: §e2", "", "");
            Modules.levelheadNetwork.value = false;
            lhAll("duels classic no title network off", "§bDuels Title: §4§lClassic Legend II", "§bDuels Title: §5§lGodlike", "", "", "");
            Modules.levelheadNetwork.value = true;
            dev.fzkc.fzhud.stats.StatsApi.devPut(dev.fzkc.fzhud.stats.PlayerData.dev(zeroId, "StarZero", false,
                    lhCounters("bw.star", 0, "duels.w", 150, "duels@classic.w", 30, "net.exp", 10000)));
            lhAll("duels classic title back", "§bDuels Title: §4§lClassic Legend II", "§bDuels Title: §5§lGodlike", "§bDuels Title: §8Rookie III", "", "");
            // the once-a-second prefetch: quiet (Bordic only, no history) and at most 20 where only the level shows,
            // nothing where the stats tab list already fetches (no denicked players here), normal in a Bed Wars game
            Object[][] pre = {
                    {null, true, false, "main lobby", "true 5"}, {null, false, false, "skywars", "true 5"},
                    {dev.fzkc.fzhud.stats.Game.TNT_TAG, false, true, "tnt tag tab list", "none"},
                    {dev.fzkc.fzhud.stats.Game.TNT_TAG, false, false, "tnt tag no tab list", "true 5"},
                    {dev.fzkc.fzhud.stats.Game.BEDWARS, false, true, "bw game", "false 5"},
                    {dev.fzkc.fzhud.stats.Game.BEDWARS, true, true, "bw lobby", "true 5"},
                    {dev.fzkc.fzhud.stats.Game.DUELS, true, false, "duels lobby", "true 5"},
            };
            for (Object[] r : pre) {
                lhLocate((dev.fzkc.fzhud.stats.Game) r[0], (Boolean) r[1], null);
                int before = dev.fzkc.fzhud.stats.StatsApi.devPrefetches.get();
                dev.fzkc.fzhud.feature.Levelhead.devPrefetch((Boolean) r[2]);
                String got = dev.fzkc.fzhud.stats.StatsApi.devPrefetches.get() == before ? "none"
                        : dev.fzkc.fzhud.stats.StatsApi.devLastQuiet + " " + dev.fzkc.fzhud.stats.StatsApi.devLastSize;
                lhExpect("prefetch " + r[3], got, (String) r[4]);
                if (!"none".equals(got)) lhExpect("prefetch cap " + r[3], String.valueOf(dev.fzkc.fzhud.stats.StatsApi.devLastSize <= (dev.fzkc.fzhud.stats.StatsApi.devLastQuiet ? 20 : 40)), "true");
            }
            // dropping old quiet copies keeps fresh and normal ones
            dev.fzkc.fzhud.stats.StatsApi.evictQuiet();
            lhExpect("evict keeps fresh", String.valueOf(dev.fzkc.fzhud.stats.StatsApi.peek(lhPlayers.get(0).getUniqueID()) != null), "true");
            lhLocate(null, true, null);
            dev.fzkc.fzhud.stats.Stats.located = false;
            lhAll("not located", "", "", "", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, false, null);
            dev.fzkc.fzhud.stats.Stats.replay = true;
            lhAll("replay", "", "", "", "", "");
            lhLocate(null, false, null);
            dev.fzkc.fzhud.stats.Stats.replay = true;
            lhAll("replay elsewhere", "", "", "", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, false, null);
            Modules.levelheadMod.enabled = false;
            lhAll("switched off", "", "", "", "", "");
            lhLocate(null, true, null);
            lhAll("switched off main lobby", "", "", "", "", "");
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, false, null);
            Modules.levelheadMod.enabled = true;
            Modules.stats.enabled = false;
            lhAll("overlay off", "", "", "", "", "");
            Modules.stats.enabled = true;
            dev.fzkc.fzhud.feature.Levelhead.devOn = false;
            lhAll("not hypixel", "", "", "", "", "");
            dev.fzkc.fzhud.feature.Levelhead.devOn = true;
            lhLocate(dev.fzkc.fzhud.stats.Game.BEDWARS, false, null);
            lhPlayers.get(0).setSneaking(true);
            lhExpect("sneaking", dev.fzkc.fzhud.feature.Levelhead.devText(lhPlayers.get(0)), "");
            lhPlayers.get(0).setSneaking(false);
            lhPlayers.get(0).setInvisible(true);
            lhExpect("invisible", dev.fzkc.fzhud.feature.Levelhead.devText(lhPlayers.get(0)), "");
            lhPlayers.get(0).setInvisible(false);
            // you: only with "自分にも出す" and in F5
            mc.gameSettings.thirdPersonView = 1;
            lhExpect("self F5 default off", dev.fzkc.fzhud.feature.Levelhead.devText(mc.thePlayer), "");
            Modules.levelheadSelf.value = true;
            lhExpect("self F5 on", dev.fzkc.fzhud.feature.Levelhead.devText(mc.thePlayer), "§bBed Wars Level: " + dev.fzkc.fzhud.stats.Game.starText(3120));
            mc.gameSettings.thirdPersonView = 0;
            lhExpect("self first person", dev.fzkc.fzhud.feature.Levelhead.devText(mc.thePlayer), "");
            mc.gameSettings.thirdPersonView = 1;
        }
        if (w == 132) shot(mc, "levelhead_self");
        if (w == 134) {
            mc.gameSettings.thirdPersonView = 0;
            Modules.levelheadSelf.value = false;
            net.minecraft.scoreboard.Scoreboard sb = mc.theWorld.getScoreboard();
            lhObjective = sb.getObjective("lhtest");
            if (lhObjective == null) lhObjective = sb.addScoreObjective("lhtest", net.minecraft.scoreboard.IScoreObjectiveCriteria.DUMMY);
            lhObjective.setDisplayName("§c❤");
            sb.setObjectiveInDisplaySlot(2, lhObjective);
            for (net.minecraft.client.entity.EntityOtherPlayerMP e : lhPlayers) sb.getValueFromObjective(e.getName(), lhObjective).setScorePoints(20);
            dev.fzkc.fzhud.anticheat.AntiCheat.devFlag(lhPlayers.get(0).getUniqueID(), lhPlayers.get(0).getName());
            dev.fzkc.fzhud.anticheat.AntiCheat.devFlag(lhPlayers.get(3).getUniqueID(), lhPlayers.get(3).getName());
            Modules.cheatOn.value = true;
            Modules.cheatNametag.value = true;
            double d0 = lhPlayers.get(0).getDistanceSqToEntity(mc.thePlayer);
            // one line: 0.276 (1.8 / custom look) or 9 * 1.15 * 0.025 (latest look, the default)
            String lineH = String.valueOf(Modules.nametags.enabled && Modules.tagStyle.get() == 0 ? dev.fzkc.fzhud.feature.Nametags.LINE_LATEST : 0.276f);
            lhExpect("ac lift with line", String.valueOf(dev.fzkc.fzhud.feature.Levelhead.lift(lhPlayers.get(0), d0)), lineH);
            lhExpect("ac lift without line", String.valueOf(dev.fzkc.fzhud.feature.Levelhead.lift(lhPlayers.get(3), d0)), "0.0");
            lhExpect("below-name lift", String.valueOf(dev.fzkc.fzhud.feature.Nametags.belowLift(lhPlayers.get(0), d0)), lineH);
        }
        if (w == 150) shot(mc, "levelhead_below_ac");
        if (w == 152) Modules.nametags.enabled = false;
        if (w == 168) shot(mc, "levelhead_below_ac_vanilla");
        if (w == 170) {
            // the network level where nothing else is shown (main lobby), FzClient nametags
            mc.theWorld.getScoreboard().setObjectiveInDisplaySlot(2, null);
            Modules.cheatOn.value = false;
            Modules.nametags.enabled = true;
            lhLocate(null, true, null);
            lhAll("main lobby shot", "§bHypixel Level: §e26", "", "§bHypixel Level: §e2", "", "");
        }
        if (w == 186) shot(mc, "levelhead_network");
        if (w == 190) {
            for (net.minecraft.client.entity.EntityOtherPlayerMP e : lhPlayers) mc.theWorld.removeEntityFromWorld(e.getEntityId());
            Modules.stats.enabled = lhOldStats;
            Modules.nametags.enabled = lhOldTags;
            Modules.levelheadMod.enabled = lhOldOn;
            Modules.levelheadSelf.value = lhOldSelf;
            Modules.levelheadNetwork.value = lhOldNet;
            Modules.cheatOn.value = lhOldCheat;
            Modules.cheatNametag.value = lhOldCheatTag;
            dev.fzkc.fzhud.feature.Levelhead.devOn = false;
            LOG.info("levelhead done");
            mc.shutdown();
        }
    }
}
