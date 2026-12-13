package dev.fzkc.fzhud.anticheat;

import com.mojang.authlib.GameProfile;
import dev.fzkc.fzhud.Modules;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.event.ClickEvent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S0BPacketAnimation;
import net.minecraft.network.play.server.S14PacketEntity;
import net.minecraft.network.play.server.S18PacketEntityTeleport;
import net.minecraft.network.play.server.S19PacketEntityHeadLook;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.network.play.server.S38PacketPlayerListItem;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.IChatComponent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=anticheat), in the test copy's single player world: made-up players (client side
 * only, moved through the real packet handlers) cheat (NoSlow, AutoBlock, Eagle, Scaffold) or play legit next to you for 60 s; then
 * the flags are checked and pictures saved (screenshots/ac_*.png). Plus 80 idle walkers for the time per tick.
 */
public final class AcGameTest {
    private AcGameTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");

    static final class Fake {
        final String name;
        final UUID id;
        final int eid;
        EntityOtherPlayerMP e;
        long sx, sy, sz;
        double x, y, z;
        float yaw, pitch;
        boolean ground = true;

        Fake(String name, int eid) {
            this(name, eid, 4);
        }

        /** version 2 = a server NPC (what a Hypixel replay shows the recorded players as). */
        Fake(String name, int eid, int version) {
            this.name = name;
            this.eid = eid;
            UUID u = UUID.nameUUIDFromBytes(("ac" + name).getBytes());
            this.id = new UUID((u.getMostSignificantBits() & ~0xF000L) | ((long) version << 12), u.getLeastSignificantBits());
        }

        /** Moves to (nx, ny, nz) with a 1/32 move packet, looks at yaw (head too). */
        void move(Minecraft mc, double nx, double ny, double nz, float nyaw, boolean onGround) {
            long tx = Math.round(nx * 32), ty = Math.round(ny * 32), tz = Math.round(nz * 32);
            byte yb = (byte) Math.round(nyaw * 256f / 360f);
            mc.getNetHandler().handleEntityMovement(new S14PacketEntity.S17PacketEntityLookMove(eid,
                    (byte) (tx - sx), (byte) (ty - sy), (byte) (tz - sz), yb, pb(), onGround));
            sx = tx;
            sy = ty;
            sz = tz;
            x = nx;
            y = ny;
            z = nz;
            yaw = nyaw;
            ground = onGround;
            mc.getNetHandler().handleEntityHeadLook(new S19PacketEntityHeadLook(e, yb));
        }

        void look(Minecraft mc, float nyaw) {
            byte yb = (byte) Math.round(nyaw * 256f / 360f);
            mc.getNetHandler().handleEntityMovement(new S14PacketEntity.S16PacketEntityLook(eid, yb, pb(), ground));
            mc.getNetHandler().handleEntityHeadLook(new S19PacketEntityHeadLook(e, yb));
            yaw = nyaw;
        }

        void teleport(Minecraft mc, double nx, double ny, double nz, float nyaw) {
            sx = Math.round(nx * 32);
            sy = Math.round(ny * 32);
            sz = Math.round(nz * 32);
            byte yb = (byte) Math.round(nyaw * 256f / 360f);
            mc.getNetHandler().handleEntityTeleport(new S18PacketEntityTeleport(eid, (int) sx, (int) sy, (int) sz, yb, pb(), true));
            mc.getNetHandler().handleEntityHeadLook(new S19PacketEntityHeadLook(e, yb));
            x = nx;
            y = ny;
            z = nz;
            yaw = nyaw;
        }

        void walk(Minecraft mc, double speed, float moveYaw, float headYaw) {
            double nx = x - Math.sin(Math.toRadians(moveYaw)) * speed, nz = z + Math.cos(Math.toRadians(moveYaw)) * speed;
            move(mc, nx, y, nz, headYaw, true);
        }

        /** The pitch as a packet byte. */
        byte pb() {
            return (byte) Math.round(pitch * 256f / 360f);
        }

        void swing(Minecraft mc) {
            mc.getNetHandler().handleAnimation(new S0BPacketAnimation(e, 0));
        }

        void hold(Item item) {
            e.setCurrentItemOrArmor(0, item == null ? null : new ItemStack(item));
        }
    }

    private static final Map<String, Fake> FAKES = new LinkedHashMap<String, Fake>();
    private static final List<Fake> CROWD = new ArrayList<Fake>();
    private static int nextId = 91000;

    private static float yawTo(Fake a, Fake b) {
        return (float) Math.toDegrees(Math.atan2(-(b.x - a.x), b.z - a.z));
    }

    private static void server(final String... cmds) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        server.addScheduledTask(() -> {
            for (String c : cmds) server.getCommandManager().executeCommand(server, c);
        });
    }

    private static Fake spawn(Minecraft mc, String name, double x, double y, double z, float yaw) {
        return spawn(mc, name, x, y, z, yaw, 4, true, 0, null);
    }

    /**
     * A made-up player. version = its UUID version (2 = NPC); tab = with a tab entry (gamemode, display name
     * JSON or null).
     */
    private static Fake spawn(Minecraft mc, String name, double x, double y, double z, float yaw, int version, boolean tab,
                              int gamemode, String displayJson) {
        Fake f = new Fake(name, nextId++, version);
        if (tab) {
            try {
                PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
                buf.writeVarIntToBuffer(0);   // ADD_PLAYER
                buf.writeVarIntToBuffer(1);
                buf.writeUuid(f.id);
                buf.writeString(name);
                buf.writeVarIntToBuffer(0);
                buf.writeVarIntToBuffer(gamemode);
                buf.writeVarIntToBuffer(50);
                buf.writeBoolean(displayJson != null);
                if (displayJson != null) buf.writeString(displayJson);
                S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
                pkt.readPacketData(buf);
                mc.getNetHandler().handlePlayerListItem(pkt);
            } catch (Exception ex) {
                LOG.error("ac tab entry", ex);
            }
        }
        EntityOtherPlayerMP e = new EntityOtherPlayerMP(mc.theWorld, new GameProfile(f.id, name));
        f.e = e;
        f.sx = Math.round(x * 32);
        f.sy = Math.round(y * 32);
        f.sz = Math.round(z * 32);
        e.serverPosX = (int) f.sx;
        e.serverPosY = (int) f.sy;
        e.serverPosZ = (int) f.sz;
        e.setPositionAndRotation(x, y, z, yaw, 0);
        e.rotationYawHead = yaw;
        mc.theWorld.addEntityToWorld(f.eid, e);
        f.x = x;
        f.y = y;
        f.z = z;
        f.yaw = yaw;
        return f;
    }

    private static void check(String what, boolean ok) {
        LOG.info((ok ? "PASS " : "FAIL ") + what);
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot " + name);
    }

    private static Fake f(String n) {
        return FAKES.get(n);
    }

    private static boolean fzTabWas, ok1310;

    public static void tick(Minecraft mc, int w) {
        if (w == 10) {
            AntiCheat.devForce = true;
            Modules.stats.enabled = true;
            Modules.cheatOn.value = true;
            Modules.cheatTab.value = true;
            Modules.cheatNametag.value = true;
            Modules.cheatChat.value = true;
            Modules.cheatNoSlow.value = true;
            Modules.cheatAutoBlock.value = true;
            Modules.cheatEagle.value = true;
            Modules.cheatScaffold.value = true;
            Modules.cheatThreshold.set(10);
            Modules.cheatCooldown.set(5);
            Modules.nametags.enabled = false;
            server("/gamemode 1 @p", "/time set 6000", "/gamerule doDaylightCycle false", "/gamerule doMobSpawning false",
                    "/tp @p 0 100 0 0 0");
        }
        if (w == 40) {
            // after the teleport, so the chunks around 0,0 are loaded on the server
            server("/kill @e[type=!Player]", "/fill -20 99 -20 10 99 20 stone", "/fill -20 100 -20 40 106 20 air",
                    "/fill 11 92 -20 40 99 20 air", "/tp @p 0 100 0 0 0");
        }
        if (w == 60) {
            mc.thePlayer.rotationYaw = 0f;
            mc.thePlayer.rotationPitch = 10f;
            String[][] defs = {
                    {"AcAutoBlock", "6", "-10"}, {"AcDummy", "6", "-7.5"},
                    {"AcLegitBlock", "6", "-18"}, {"AcDummy4", "6", "-15.5"},
                    {"AcNoSlow", "-4", "-12"}, {"AcEagle", "-8", "-6"},
                    {"AcLegitRun", "-17", "-10"}, {"AcScaffold", "2", "-15"},
            };
            for (String[] d : defs) FAKES.put(d[0], spawn(mc, d[0], Double.parseDouble(d[1]), 100, Double.parseDouble(d[2]), 0));
            // 80 idle walkers far away (time per tick)
            java.util.Random r = new java.util.Random(3);
            for (int i = 0; i < 80; i++) {
                CROWD.add(spawn(mc, "AcCrowd" + i, -19 + r.nextDouble() * 6, 100, -19 + r.nextDouble() * 38, r.nextFloat() * 360));
            }
            f("AcAutoBlock").hold(Items.diamond_sword);
            f("AcLegitBlock").hold(Items.diamond_sword);
            f("AcNoSlow").hold(Items.diamond_sword);
            f("AcEagle").hold(Item.getItemFromBlock(Blocks.wool));
            f("AcScaffold").hold(Item.getItemFromBlock(Blocks.wool));
            f("AcLegitRun").hold(Item.getItemFromBlock(Blocks.wool));
        }
        if (w >= 80 && w < 1290) script(mc, w);
        if (w == 400) LOG.info("ac game time per tick (93 players) = " + Math.round(AntiCheat.devMicros()) + " us, tracks=" + AntiCheat.devTracks());
        if (w == 1200) LOG.info("ac game time per tick (93 players) = " + Math.round(AntiCheat.devMicros()) + " us, tracks=" + AntiCheat.devTracks());
        if (w == 1300) {
            Map<String, String> want = new LinkedHashMap<String, String>();
            want.put("AcAutoBlock", "AB");
            want.put("AcNoSlow", "NS");
            want.put("AcEagle", "EG");
            want.put("AcScaffold", "SC");
            for (Fake fk : FAKES.values()) {
                String got = AntiCheat.devFlags(fk.id), vl = AntiCheat.devVl(fk.id);
                if ("AcLegitBlock".equals(fk.name)) {
                    // every sword drop only in metadata packets within the tick: Mellow sees the sword up all the time
                    LOG.info("ac game REPORT " + fk.name + " (block-hitting, drops never seen) flags=" + got + " vl=" + vl);
                    continue;
                }
                String w1 = want.get(fk.name);
                check("ac game " + fk.name + " flags=" + got + " want=" + (w1 == null ? "" : w1) + " vl=" + vl,
                        w1 == null ? got.isEmpty() : got.equals(w1));
            }
            int crowd = 0;
            for (Fake fk : CROWD) if (!AntiCheat.devFlags(fk.id).isEmpty()) crowd++;
            check("ac game crowd flagged=" + crowd, crowd == 0);
            String self = AntiCheat.devFlags(mc.thePlayer.getUniqueID());
            check("ac game self flags=" + self + " tracked=" + AntiCheat.devTracked(mc.thePlayer.getEntityId()),
                    self.isEmpty() && !AntiCheat.devTracked(mc.thePlayer.getEntityId()));
            IChatComponent last = AntiCheat.devLastLine();
            String lastText = last == null ? "" : last.getUnformattedText();
            LOG.info("ac game chat lines=" + AntiCheat.devAlertLines() + " last: " + lastText);
            // 4 cheaters, repeated after the 5 s cooldown while their levels go up
            check("ac game chat lines=" + AntiCheat.devAlertLines() + " (repeats after the cooldown)", AntiCheat.devAlertLines() >= 8);
            check("ac game alert shows the VL", lastText.contains("(VL "));
            for (String n : new String[]{"AcAutoBlock", "AcEagle", "AcDummy"}) {
                LOG.info("ac game tab badges " + n + " = '" + AntiCheat.tabBadges(mc.getNetHandler().getPlayerInfo(f(n).id)) + "'");
            }
            AntiCheat.debug = true;
            ok1310 = true;
            // the crowd leaves (the tab list shows 80 at most)
            try {
                PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
                buf.writeVarIntToBuffer(4);   // REMOVE_PLAYER
                buf.writeVarIntToBuffer(CROWD.size());
                for (Fake c : CROWD) buf.writeUuid(c.id);
                S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
                pkt.readPacketData(buf);
                mc.getNetHandler().handlePlayerListItem(pkt);
            } catch (Exception ex) {
                LOG.error("ac tab remove", ex);
            }
            for (Fake c : CROWD) mc.theWorld.removeEntityFromWorld(c.eid);
        }
        if (w == 1312 && ok1310) {
            List<String> dbg = AntiCheat.devDebugLines();
            LOG.info("ac game debug lines: " + dbg);
            check("ac game /fzac debug shows Mellow VLs", dbg.toString().replaceAll("§.", "").matches(".*AcEagle Eagle [0-9.]+/10.*"));
            AntiCheat.debug = false;
        }
        if (w == 1305) KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), true);
        if (w == 1322) shot(mc, "ac_tab_vanilla");
        if (w == 1323 || w == 1336) {
            // the FzClient tab list on for one picture, then back as it was
            try {
                java.lang.reflect.Field tf = dev.fzkc.fzhud.FzHud.class.getDeclaredField("tab");
                tf.setAccessible(true);
                dev.fzkc.fzhud.config.Module tab = (dev.fzkc.fzhud.config.Module) tf.get(null);
                if (w == 1323) {
                    fzTabWas = tab.enabled;
                    tab.enabled = true;
                    dev.fzkc.fzhud.FzHud.tabToggled = true;   // also opens it when the tab list is in toggle mode
                } else {
                    tab.enabled = fzTabWas;
                    dev.fzkc.fzhud.FzHud.tabToggled = false;
                }
            } catch (Exception ex) {
                LOG.error("ac tab", ex);
            }
        }
        if (w == 1335) {
            shot(mc, "ac_tab");
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), false);
        }
        if (w == 1340) {
            Fake ns = f("AcNoSlow");
            ns.e.setEating(false);
            ns.teleport(mc, -4, 100, 4, 180);
            server("/tp @p -4 100 0 0 5");
            mc.thePlayer.rotationYaw = 0f;
            mc.thePlayer.rotationPitch = 5f;
        }
        if (w == 1342) { mc.thePlayer.rotationYaw = 0f; mc.thePlayer.rotationPitch = 5f; }
        if (w == 1360) shot(mc, "ac_nametag_vanilla");
        if (w == 1365) Modules.nametags.enabled = true;
        if (w == 1385) shot(mc, "ac_nametag_fz");
        if (w == 1390) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat());
        if (w == 1410) {
            shot(mc, "ac_chat");
            IChatComponent line = AntiCheat.devLastLine();
            String click = "";
            if (line != null) {
                for (IChatComponent c : line.getSiblings()) {
                    ClickEvent ce = c.getChatStyle().getChatClickEvent();
                    if (ce != null) click = ce.getAction() + " " + ce.getValue();
                }
            }
            LOG.info("ac game last chat line: " + (line == null ? "" : line.getUnformattedText()) + " | click=" + click);
            check("ac game chat button suggests /wdr", click.startsWith("SUGGEST_COMMAND /wdr Ac"));
            mc.displayGuiScreen(null);
        }
        if (w == 1420) {
            dev.fzkc.fzhud.gui.SettingsScreen sc = new dev.fzkc.fzhud.gui.SettingsScreen(Modules.stats, null);
            try {
                java.lang.reflect.Field fp = sc.getClass().getDeclaredField("page");
                fp.setAccessible(true);
                fp.setInt(sc, 6);
            } catch (Exception ex) {
                LOG.error("ac page", ex);
            }
            mc.displayGuiScreen(sc);
        }
        if (w == 1450) {
            shot(mc, "ac_settings");
            Modules.langChoice.index = 1;
        }
        if (w == 1465) {
            shot(mc, "ac_settings_en");
            Modules.langChoice.index = 0;
            mc.displayGuiScreen(null);
        }
        if (w == 1470) f("AcNoSlow").e.setInvisible(true);
        if (w == 1490) shot(mc, "ac_invisible");
        if (w == 1500) {
            LOG.info("ac game done");
            mc.shutdown();
        }
    }

    // ================================================================ replay (-Dfzclient.uitest=acreplay)

    private static java.io.File recFile;

    /**
     * A Hypixel replay, simulated: the recorded players are NPCs (UUID version 2, no tab entry); another viewer is
     * in the tab as "[Viewer]" (one in spectator mode, one not), and a real player (version 4) stands there too. Like
     * Mellow, the checks run on every player in the replay (the viewers excepted) at any playback speed: the
     * sprint-blocking NPC is flagged (the alert says "replay"), the runner is not. As a live game again everyone is
     * still watched. Plus /fzac debug, /fzac replay, /fzac rec and the replay speed tracking (shown in the alerts).
     */
    public static void replayTick(Minecraft mc, int w) {
        if (w == 10) {
            AntiCheat.devForce = true;
            Modules.stats.enabled = true;
            Modules.cheatOn.value = true;
            Modules.cheatTab.value = true;
            Modules.cheatNametag.value = true;
            Modules.cheatChat.value = true;
            server("/gamemode 1 @p", "/time set 6000", "/gamerule doDaylightCycle false", "/gamerule doMobSpawning false",
                    "/tp @p 0 100 0 0 0");
        }
        if (w == 40) {
            server("/kill @e[type=!Player]", "/fill -20 99 -20 10 99 20 stone", "/fill -20 100 -20 40 106 20 air",
                    "/tp @p 0 100 0 0 0");
        }
        if (w == 60) {
            AntiCheat.devReplay(true, 2);
            check("ac replay play button", ReplayState.isPlayButton("PLAY") && ReplayState.isPlayButton("CLICK TO PLAY")
                    && !ReplayState.isPlayButton("REPLAY SETTINGS") && !ReplayState.isPlayButton("PLAY AGAIN")
                    && !ReplayState.isPlayButton("DISPLAY"));
            AntiCheat.debug = true;
            mc.thePlayer.rotationYaw = 0f;
            FAKES.put("RpNoSlow", spawn(mc, "RpNoSlow", -6, 100, -12, 0, 2, false, 0, null));
            FAKES.put("RpRunner", spawn(mc, "RpRunner", -15, 100, -10, 0, 2, false, 0, null));
            FAKES.put("RpViewer", spawn(mc, "RpViewer", 3, 100, 5, 0, 4, true, 3, "{\"text\":\"§7[Viewer] RpViewer\"}"));
            FAKES.put("RpViewer2", spawn(mc, "RpViewer2", 4, 100, 6, 0, 4, true, 0, "{\"text\":\"§7[Viewer] RpViewer2\"}"));
            FAKES.put("RpReal", spawn(mc, "RpReal", -2, 100, 8, 0, 4, true, 0, null));
            f("RpNoSlow").hold(Items.diamond_sword);
            for (String n : new String[]{"RpViewer", "RpViewer2", "RpReal"}) f(n).hold(Items.diamond_sword);
        }
        if (w == 120) {
            recFile = null;
            AntiCheat.toggleRecording(mc, null);
            recFile = AcRecorder.file;
        }
        if (w == 320) AntiCheat.toggleRecording(mc, null);
        if (w >= 80 && w < 700) {
            int s = w - 80;
            replayNoSlow(mc, s);
            Fake lr = f("RpRunner");
            lr.e.setSprinting(true);
            int side = (s / 24) % 4;
            float dir = new float[]{0f, 270f, 180f, 90f}[side];
            int jp = s % 12;
            double yOff = 1.25 * Math.sin(Math.PI * jp / 12.0);
            double nx = lr.x - Math.sin(Math.toRadians(dir)) * 0.3, nz = lr.z + Math.cos(Math.toRadians(dir)) * 0.3;
            lr.move(mc, nx, 100 + yOff, nz, dir, jp == 0);
            // the other viewers and the real player sprint with the sword up too until 2 s in: the viewers are never
            // watched; the real player is (every player is, like Mellow) but stops before a flag (VL 5 or so)
            for (String n : new String[]{"RpViewer", "RpViewer2", "RpReal"}) {
                Fake v = f(n);
                boolean on = s < 40;
                v.e.setSprinting(on);
                v.e.setEating(on);
                v.walk(mc, on ? 0.28 : 0.1, (s / 60) % 2 == 0 ? 0 : 180, (s / 60) % 2 == 0 ? 0 : 180);
            }
        }
        if (w == 400) {
            check("ac replay status " + AntiCheat.devStatus(), AntiCheat.devStatus().contains("replay=true"));
            String on = AntiCheat.devParamsOn();
            check("ac replay checks " + on, on.startsWith("NS,AB,EG,SC") && on.contains("threshold=10"));
            check("ac replay NPCs watched", AntiCheat.devTracked(f("RpNoSlow").eid) && AntiCheat.devTracked(f("RpRunner").eid));
            check("ac replay viewer (spectator) not watched", !AntiCheat.devTracked(f("RpViewer").eid));
            check("ac replay viewer ([Viewer]) not watched", !AntiCheat.devTracked(f("RpViewer2").eid));
            check("ac replay real player watched (every player, like Mellow)", AntiCheat.devTracked(f("RpReal").eid));
            List<String> dbg = AntiCheat.devDebugLines();
            LOG.info("ac replay debug lines: " + dbg);
            check("ac replay debug lines show VLs", dbg.size() >= 3 && dbg.toString().replaceAll("§.", "").contains("RpNoSlow NoSlow ") && dbg.toString().contains("/10"));
            net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzac replay");
            net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzac help");
            net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzac");
            int rows = -1;
            String head = "";
            if (recFile != null) {
                try {
                    List<String> lines = java.nio.file.Files.readAllLines(recFile.toPath(), java.nio.charset.StandardCharsets.UTF_8);
                    rows = lines.size() - 1;
                    head = lines.isEmpty() ? "" : lines.get(0);
                } catch (Exception ex) {
                    LOG.error("ac rec read", ex);
                }
            }
            LOG.info("ac replay rec file " + recFile + " rows=" + rows + " header=" + head);
            check("ac replay recorder rows=" + rows, recFile != null && rows >= 200 && !AcRecorder.on()
                    && head.equals("tick,name,entity,x,y,z,yaw,pitch,updated,sprint,sneak,using,held,swing,hurt,replay,speed"));
            shot(mc, "ac_replay_debug");
        }
        if (w == 680) {
            String ns = AntiCheat.devReplayFlags("RpNoSlow"), run = AntiCheat.devReplayFlags("RpRunner");
            check("ac replay RpNoSlow flags=" + ns + " want=NS vl=" + AntiCheat.devVl(AntiCheat.devReplayKey("RpNoSlow")), ns.equals("NS"));
            check("ac replay RpRunner flags=" + run + " want=", run.isEmpty());
            for (String n : new String[]{"RpViewer", "RpViewer2", "RpReal"}) {
                String g = AntiCheat.devFlags(f(n).id);
                check("ac replay " + n + " flags=" + g + " want= vl=" + AntiCheat.devVl(f(n).id), g.isEmpty());
            }
            IChatComponent line = AntiCheat.devLastLine();
            String txt = line == null ? "" : line.getUnformattedText();
            LOG.info("ac replay last chat line: " + txt);
            check("ac replay alert says replay and VL", (txt.contains("リプレイ") || txt.contains("Replay")) && txt.contains("(VL "));
            shot(mc, "ac_replay_chat");
        }
        if (w == 688) {
            // the verdict drops for a moment and comes back: the speed is no longer known to be 1x
            ReplayState.paused = true;
            ReplayState.setActive(false);
            ReplayState.setActive(true);
            check("ac replay flicker: speed unknown, pause kept", !ReplayState.normalSpeed() && !ReplayState.speedKnown
                    && ReplayState.paused);
            AntiCheat.devReplay(true, 2);
        }
        if (w == 690) {
            mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiChest(mc.thePlayer.inventory,
                    new net.minecraft.inventory.InventoryBasic("Replay Settings", true, 27)));
        }
        if (w == 694) {
            check("ac replay menu: speed unknown", !ReplayState.speedKnown && !ReplayState.normalSpeed());
            mc.displayGuiScreen(null);
            AntiCheat.devReplay(true, 2);
        }
        if (w == 700) AntiCheat.devUse("Increase Speed");
        if (w == 703) AntiCheat.devUse("Increase Speed");   // within 3 ticks: the same click
        if (w >= 700 && w < 760) replayNoSlow(mc, w - 80);
        if (w == 712) {
            // Mellow does not know replays: all checks keep running at any speed
            String on = AntiCheat.devParamsOn();
            check("ac replay after a speed click: speed unknown, checks still on " + on, !ReplayState.speedKnown
                    && on.startsWith("NS,AB,EG,SC") && AntiCheat.devTracked(f("RpNoSlow").eid));
            AntiCheat.devReplay(false, 2);
        }
        if (w >= 712 && w < 760) f("RpReal").walk(mc, 0.1, 0, 0);
        if (w == 760) {
            check("ac live: NPCs watched too (every player, like Mellow)", AntiCheat.devTracked(f("RpNoSlow").eid)
                    && AntiCheat.devTracked(f("RpRunner").eid));
            check("ac live real player watched", AntiCheat.devTracked(f("RpReal").eid));
            check("ac live status " + AntiCheat.devStatus(), AntiCheat.devStatus().contains("replay=false"));
            Modules.cheatOn.value = false;
        }
        if (w == 764) {
            // /fzac rec while the detection is off: refused (no empty file)
            AntiCheat.toggleRecording(mc, null);
            check("ac rec refused while off", !AcRecorder.on());
            Modules.cheatOn.value = true;
        }
        if (w == 770) {
            // a speed click before the replay was recognised: it does not start at a "known" 1x
            ReplayState.wasActiveInWorld = false;
            ReplayState.clickedWhileOff = false;
            AntiCheat.devUse("Increase Speed");
            boolean remembered = ReplayState.clickedWhileOff;
            ReplayState.setActive(true);
            check("ac replay click before recognised: speed unknown", remembered && !ReplayState.speedKnown);
            ReplayState.setActive(false);
        }
        if (w == 780) {
            AntiCheat.debug = false;
            AntiCheat.devForce = false;
            LOG.info("ac replay done");
            mc.shutdown();
        }
    }

    /** The replayed NPC that sprints back and forth with the sword up. */
    private static void replayNoSlow(Minecraft mc, int s) {
        Fake ns = f("RpNoSlow");
        boolean fwd = (s / 50) % 2 == 0;
        ns.e.setSprinting(true);
        ns.e.setEating(true);
        ns.walk(mc, 0.28, fwd ? 0 : 180, fwd ? 0 : 180);
    }

    /** A metadata packet setting a fake's "using an item" bit, through the real packet handler. */
    private static void useFlag(Minecraft mc, Fake fk, boolean using) {
        try {
            byte flags = fk.e.getDataWatcher().getWatchableObjectByte(0);
            flags = (byte) (using ? flags | 0x10 : flags & ~0x10);
            PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
            buf.writeVarIntToBuffer(fk.eid);
            buf.writeByte(0);        // type byte (0), index 0
            buf.writeByte(flags);
            buf.writeByte(127);      // end of list
            net.minecraft.network.play.server.S1CPacketEntityMetadata pkt = new net.minecraft.network.play.server.S1CPacketEntityMetadata();
            pkt.readPacketData(buf);
            mc.getNetHandler().handleEntityMetadata(pkt);
        } catch (Exception ex) {
            LOG.error("ac metadata", ex);
        }
    }

    private static void script(Minecraft mc, int w) {
        int s = w - 80;
        // ---- AutoBlock: sword up all the time, hits every 2 ticks for 3 s, then 5 s rest
        Fake ab = f("AcAutoBlock"), dummy = f("AcDummy");
        ab.e.setEating(true);
        int ph = s % 160;
        if (ph < 60 && ph % 2 == 0) {
            ab.look(mc, yawTo(ab, dummy) + (ph % 4 == 0 ? 2 : -2));
            ab.swing(mc);
            mc.getNetHandler().handleEntityStatus(new S19PacketEntityStatus(dummy.e, (byte) 2));
        } else if (ph % 2 == 1) {
            ab.look(mc, yawTo(ab, dummy) + (ph % 4 == 1 ? 1 : -1));
        }
        // ---- legit block-hitting, every drop bunched: the sword goes down and up again within the tick of each
        // hit (two real metadata packets), so the entity never shows the gap (report only)
        Fake lb = f("AcLegitBlock"), d4 = f("AcDummy4");
        int lp = s % 160;
        boolean fighting = lp < 60;
        int k = lp % 5;
        lb.e.setEating(fighting);
        lb.look(mc, yawTo(lb, d4) + (s % 2 == 0 ? 1 : -1));
        if (fighting && k == 4) {
            useFlag(mc, lb, false);
            lb.swing(mc);
            mc.getNetHandler().handleEntityStatus(new S19PacketEntityStatus(d4.e, (byte) 2));
            useFlag(mc, lb, true);
        }
        // ---- NoSlow: sprints back and forth with the sword up (sword down 24 ticks at each end)
        Fake ns = f("AcNoSlow");
        int np = s % 110;
        boolean forward = (s / 110) % 2 == 0;
        if (np < 86) {
            ns.e.setEating(true);
            ns.e.setSprinting(true);
            ns.walk(mc, 0.28, forward ? 0 : 180, forward ? 0 : 180);
        } else {
            ns.e.setEating(false);
            ns.e.setSprinting(false);
            if (np % 2 == 0) ns.look(mc, forward ? 0 : 180);
        }
        // ---- Eagle: walks backwards looking down with wool, a 2-tick crouch every 8 ticks, swing as it stands up
        Fake eg = f("AcEagle");
        boolean egf = (s / 80) % 2 == 0;
        eg.pitch = 80f;
        int ep = s % 8;
        if (ep == 0) eg.e.setSneaking(true);
        if (ep == 2) {
            eg.e.setSneaking(false);
            eg.swing(mc);
        }
        eg.walk(mc, ep < 2 ? 0.05 : 0.15, egf ? 180 : 0, egf ? 0 : 180);
        // ---- Scaffold: sprint-jumps backwards at 6 b/s looking down with wool, a swing every 3 ticks
        Fake sc = f("AcScaffold");
        boolean scf = (s / 60) % 2 == 0;
        sc.pitch = 80f;
        sc.e.setSprinting(true);
        if (s % 3 == 0) sc.swing(mc);
        int sj = s % 12;
        double sy = 100 + 1.25 * Math.sin(Math.PI * sj / 12.0);
        double sz = sc.z + (scf ? 0.3 : -0.3);
        sc.move(mc, sc.x, sy, sz, scf ? 180 : 0, sj == 0);
        // ---- legit runner: sprint-jumps around a square holding wool
        Fake lr = f("AcLegitRun");
        lr.e.setSprinting(true);
        int side = (s / 24) % 4;
        float dir = new float[]{0f, 270f, 180f, 90f}[side];
        int jp = s % 12;
        double yOff = 1.25 * Math.sin(Math.PI * jp / 12.0);
        double nx = lr.x - Math.sin(Math.toRadians(dir)) * 0.3, nz = lr.z + Math.cos(Math.toRadians(dir)) * 0.3;
        lr.move(mc, nx, 100 + yOff, nz, dir, jp == 0);
        // ---- the crowd strolls around
        for (int i = 0; i < CROWD.size(); i++) {
            Fake c = CROWD.get(i);
            if ((s + i) % 2 != 0) continue;
            float d = c.yaw + (float) Math.sin((s + i * 7) * 0.05) * 6f;
            double cx = c.x - Math.sin(Math.toRadians(d)) * 0.4, cz = c.z + Math.cos(Math.toRadians(d)) * 0.4;
            if (cx < -19.5 || cx > -13 || cz < -19.5 || cz > 19.5) d += 180;
            c.walk(mc, 0.4, d, d);
        }
    }
}
