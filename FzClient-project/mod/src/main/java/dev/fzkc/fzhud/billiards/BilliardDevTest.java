package dev.fzkc.fzhud.billiards;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.client.BilliardGate;
import dev.fzkc.fzhud.billiards.client.BilliardHud;
import dev.fzkc.fzhud.billiards.client.BilliardInput;
import dev.fzkc.fzhud.billiards.client.BilliardRenderer;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.billiards.game.BilliardSim;
import dev.fzkc.fzhud.billiards.game.Snap;
import dev.fzkc.fzhud.billiards.gui.BilliardMenuScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardPauseScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardResultScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardScreen;
import dev.fzkc.fzhud.billiards.net.BilliardNet;
import dev.fzkc.fzhud.billiards.net.BilliardNetTest;
import dev.fzkc.fzhud.billiards.net.Room;
import dev.fzkc.fzhud.stats.GamePhase;
import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Billiards dev checks (-Dfzclient.uitest=...): bilsim (the logic on its own), billiards (vs CPU in the test world,
 * with pictures), bilgate (the lobby-only rule with a made-up Hypixel location), bilnet (two made-up players through
 * a local test worker). Only reached from DevTest, which is not registered without the option.
 */
public final class BilliardDevTest {
    private BilliardDevTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;

    private static void ok(boolean c, String what) {
        if (c) {
            pass++;
            LOG.info("bil ok   " + what);
        } else {
            fail++;
            LOG.info("bil FAIL " + what);
        }
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }

    /** Modes that need no world: true when handled. */
    public static boolean noWorld(final Minecraft mc, int t, String mode) {
        if ("bilsim".equals(mode)) {
            if (t == 40) {
                BilliardSim.Result r = BilliardSim.run(Integer.getInteger("fzclient.bilsim", 200), 20261214L);
                for (String l : r.log.toString().split("\n")) if (!l.isEmpty()) LOG.info(l);
                LOG.info("bilsim " + (r.failures == 0 ? "ok " + r.games : "FAILED") + " " + r);
                mc.shutdown();
            }
            return true;
        }
        if ("bilnet".equals(mode)) {
            if (t == 40) {
                Thread th = new Thread(() -> {
                    BilliardNetTest.run();
                    mc.addScheduledTask(mc::shutdown);
                }, "FzClient-bilnet");
                th.setDaemon(true);
                th.start();
            }
            return true;
        }
        return false;
    }

    public static void tick(Minecraft mc, int w, String mode) {
        // the test world needs about 15 s before its chunks show up in pictures
        if ("billiards".equals(mode)) { if (w >= 300) cpu(mc, w - 300); }
        else if ("bilgate".equals(mode)) gate(mc, w);
    }

    // ------------------------------------------------------------------ vs CPU in the test world

    private static int styleBefore = -1;

    private static void cpu(Minecraft mc, int w) {
        // the test window may get real mouse moves: the view is held where the test needs it
        if (w >= 64 && w < 130) {
            mc.thePlayer.rotationYaw = -90f;
            mc.thePlayer.rotationPitch = 40f;
        }
        if (w >= 430 && w < 446) {
            mc.thePlayer.rotationYaw = -90f;
            mc.thePlayer.rotationPitch = 40f;
            if (mc.currentScreen != null) mc.displayGuiScreen(null);
        }
        if (w == 30) {
            Modules.billiards.enabled = true;
            BilliardNet.devNoNet = true;   // nothing goes to a worker from this test
            mc.thePlayer.rotationYaw = -90f;   // facing +X: the table goes in front, the cue ball 2 blocks away
            mc.thePlayer.rotationPitch = 20f;
            // (the menu picture is taken at the end, after the table pictures)
        }
        if (w == 64) {
            BilliardSession.startCpu(false);
            ok(BilliardSession.game != null && BilliardSession.mode == BilliardSession.Mode.CPU, "CPU game started");
            mc.thePlayer.rotationYaw = -90f;
            mc.thePlayer.rotationPitch = 40f;
        }
        if (w == 100) {
            shot(mc, "billiards_table");
            ok(BilliardRenderer.drawn > 0 && BilliardHud.drawn > 0, "table and HUD drawn (" + BilliardRenderer.drawn + "/" + BilliardHud.drawn + ")");
            ok(BilliardSession.game.getCurrentPlayer().equals(mc.thePlayer.getGameProfile().getName()), "human breaks");
        }
        if (w == 104) {   // aim at the rack: the cue ball is at (1.5, 1.5), the head ball at (4.5, 1.5)
            mc.thePlayer.rotationYaw = -90f;
            BilliardInput.devUseKey = 1;
        }
        if (w == 106) ok(BilliardInput.chargingNow(), "charging while the use key is held");
        if (w == 122) shot(mc, "billiards_aim");
        if (w == 124) BilliardInput.devUseKey = 0;   // let go: the shot
        if (w == 126) ok(BilliardSession.game.getState() == BilliardGame.State.MOVING && BilliardSession.game.getShotCount() == 1, "shot made, balls moving");
        if (w == 131) shot(mc, "billiards_roll");
        if (w == 126 + 300) {
            BilliardGame g = BilliardSession.game;
            ok(g.getShotCount() >= 2 || g.getState() == BilliardGame.State.GAME_OVER || mc.thePlayer.getGameProfile().getName().equals(g.getCurrentPlayer()),
                    "CPU played its turn (shots=" + g.getShotCount() + ", turn " + g.getCurrentPlayer() + ")");
        }
        if (w == 200) shot(mc, "billiards_cpu");
        if (w == 430) {
            // ball in hand for me, so the placing can be shown: the table as it is, cue ball off, my turn
            BilliardGame g = BilliardSession.game;
            if (g.getState() == BilliardGame.State.MOVING) g.fastForward();
            Snap s = g.snapshot();
            java.util.List<double[]> keep = new java.util.ArrayList<double[]>();
            for (double[] b : s.balls) if (b[0] != 0) keep.add(b);
            s.balls = keep.toArray(new double[0][]);
            s.state = BilliardGame.State.BALL_IN_HAND.ordinal();
            s.current = 0;
            s.winner = -1;
            g.restore(s);
            mc.thePlayer.rotationYaw = -90f;
            mc.thePlayer.rotationPitch = 40f;
        }
        if (w == 440) shot(mc, "billiards_place");
        if (w == 442) BilliardInput.devUseKey = 1;
        if (w == 444) BilliardInput.devUseKey = 0;
        if (w == 446) ok(BilliardSession.game.getCueBall() != null && BilliardSession.game.getState() == BilliardGame.State.READY,
                "cue ball placed (state " + BilliardSession.game.getState() + ")");
        if (w == 450) mc.displayGuiScreen(new BilliardPauseScreen(null));
        if (w == 470) shot(mc, "billiards_pause");
        if (w == 472) {
            mc.displayGuiScreen(null);
            BilliardSession.giveUp();
            ok(mc.currentScreen instanceof BilliardResultScreen, "result screen opens on resign");
        }
        if (w == 492) shot(mc, "billiards_result");
        if (w == 494) {
            styleBefore = Modules.uiStyle.index;
            mc.displayGuiScreen(new BilliardMenuScreen(null));
        }
        for (int i = 0; i < 5; i++) {
            if (w == 500 + i * 20) Modules.uiStyle.index = i;
            if (w == 515 + i * 20) shot(mc, i == 0 ? "billiards_menu" : "billiards_menu_style" + i);
        }
        if (w == 610) {
            Modules.uiStyle.index = styleBefore;
            mc.displayGuiScreen(null);
            BilliardSession.quit();
            ok(BilliardSession.game == null, "table put away");
            LOG.info("billiards test: " + pass + " passed, " + fail + " failed");
            mc.shutdown();
        }
    }

    // ------------------------------------------------------------------ the lobby-only rule

    private static int hashBefore, drawnAt, hudAt;

    private static void place(boolean located, boolean inLobby, boolean lobby, String type, String mode, String lobbyName, int phase, boolean replay) {
        Stats.located = located;
        Stats.inLobby = inLobby;
        Stats.lobby = lobby;
        Stats.locType = type;
        Stats.locMode = mode;
        Stats.locLobby = lobbyName;
        Stats.replay = replay;
        GamePhase.devForce(phase);
    }

    private static int aways(String which) {
        int n = 0;
        synchronized (BilliardNet.devCalls) {
            for (String s : BilliardNet.devCalls) if (s.equals("/bl/away away=" + which)) n++;
        }
        return n;
    }

    private static void gate(Minecraft mc, int w) {
        if (w == 30) {
            Modules.billiards.enabled = true;
            BilliardNet.devNoNet = true;
            BilliardGate.devHypixel = 1;
            place(true, true, true, "BEDWARS", "LOBBY", "bedwarslobby12", -1, false);
            ok(BilliardGate.allowed(), "Bed Wars main lobby: allowed");
            place(true, true, true, "LIMBO", null, null, -1, false);
            ok(BilliardGate.allowed(), "Limbo (no mode, no lobby name): allowed");
            place(true, false, false, "HOUSING", "dynamic", null, -1, false);
            ok(BilliardGate.allowed(), "Housing: allowed");
            place(true, false, false, "BEDWARS", "BEDWARS_EIGHT_TWO", null, 0, false);
            ok(!BilliardGate.allowed(), "Bed Wars waiting room: not allowed");
            place(true, false, false, "BEDWARS", "BEDWARS_EIGHT_TWO", null, 1, false);
            ok(!BilliardGate.allowed(), "Bed Wars game started: not allowed");
            place(true, true, true, "BEDWARS", "LOBBY", "bedwarslobby12", -1, true);
            ok(!BilliardGate.allowed(), "replay: not allowed");
            place(false, false, true, null, null, null, -1, false);
            ok(!BilliardGate.allowed() && BilliardGate.unknown(), "not located yet: hidden (unknown)");
            Modules.billiards.enabled = false;
            place(true, true, true, "BEDWARS", "LOBBY", "bedwarslobby12", -1, false);
            ok(!BilliardGate.allowed(), "module off: not allowed");
            Modules.billiards.enabled = true;
        }
        if (w == 40) {
            // a match in the lobby, in a room (the worker is not reached: devNoNet), aiming
            mc.thePlayer.rotationYaw = -90f;
            mc.thePlayer.rotationPitch = 28f;
            BilliardSession.startCpu(false);
            com.google.gson.JsonObject r = new com.google.gson.JsonObject();
            r.addProperty("code", "TEST");
            r.addProperty("side", 0);
            r.addProperty("status", "playing");
            r.addProperty("host_name", "Host");
            r.addProperty("guest", "b");
            r.addProperty("guest_name", "Guest");
            BilliardSession.room = Room.from(r);
            BilliardInput.devUseKey = 1;
        }
        if (w == 50) {
            hashBefore = BilliardSession.game.hash();
            ok(BilliardInput.chargingNow() && BilliardInput.frozen(mc.thePlayer), "aiming (movement held) in the lobby");
        }
        if (w == 60) {
            shot(mc, "billiards_gate_lobby");
            place(true, false, false, "BEDWARS", "BEDWARS_EIGHT_TWO", null, 0, false);   // the queue pops: a waiting room
        }
        if (w == 62) {
            ok(!BilliardInput.frozen(mc.thePlayer), "movement keys given back");
            ok(!BilliardInput.chargingNow(), "aiming put down");
            ok(!BilliardSession.active(), "mouse / use key not intercepted (inactive)");
            ok(aways("1") == 1, "/bl/away 1 sent once " + BilliardNet.devCalls);
            drawnAt = BilliardRenderer.drawn;
            hudAt = BilliardHud.drawn;
            BilliardInput.devUseKey = -1;
        }
        if (w == 66) net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fz billiards");
        if (w == 90) {
            ok(BilliardRenderer.drawn == drawnAt && BilliardHud.drawn == hudAt, "nothing drawn in the waiting room");
            ok(dev.fzkc.fzhud.stats.StatsCommand.pendingScreen == null && !(mc.currentScreen instanceof BilliardScreen), "/fz billiards refused");
            ok(aways("1") == 1, "away still sent only once");
            shot(mc, "billiards_gate_game");
            place(true, true, true, "BEDWARS", "LOBBY", "bedwarslobby3", -1, false);   // back to a lobby
        }
        if (w == 93) {
            ok(BilliardSession.game != null && BilliardSession.game.hash() == hashBefore, "table kept, same hash after coming back");
            ok(aways("0") == 1, "/bl/away 0 sent once");
            ok(BilliardRenderer.drawn > drawnAt, "drawn again");
        }
        if (w == 95) mc.displayGuiScreen(new BilliardPauseScreen(null));
        if (w == 100) {
            ok(mc.currentScreen instanceof BilliardPauseScreen, "pause menu open in the lobby");
            place(true, false, false, "BEDWARS", "BEDWARS_EIGHT_TWO", null, 1, false);   // sent straight into a game
        }
        if (w == 102) ok(!(mc.currentScreen instanceof BilliardScreen), "billiards screen closed at once");
        if (w == 104) place(true, true, true, "BEDWARS", "LOBBY", "bedwarslobby3", -1, false);
        if (w == 110) {
            BilliardNet.devCalls.clear();
            place(false, false, true, null, null, null, -1, false);   // a world change: not known yet where this is
        }
        if (w == 110 + 100) ok(aways("1") == 0, "unknown for 5 s: no away");
        if (w == 110 + 180) {
            ok(aways("1") == 1, "unknown for 9 s: away sent");
            place(true, true, true, "BEDWARS", "LOBBY", "bedwarslobby3", -1, false);
        }
        if (w == 110 + 190) {
            BilliardSession.room = null;
            BilliardSession.quit();
            GamePhase.devForce(-1);
            BilliardGate.devHypixel = -1;
            LOG.info("bilgate test: " + pass + " passed, " + fail + " failed");
            mc.shutdown();
        }
    }
}
