package dev.fzkc.fzhud.billiards.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.game.BilliardAI;
import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.billiards.game.BilliardText;
import dev.fzkc.fzhud.billiards.gui.BilliardMenuScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardPauseScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardResultScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardScreen;
import dev.fzkc.fzhud.billiards.net.BilliardInvites;
import dev.fzkc.fzhud.billiards.net.BilliardNet;
import dev.fzkc.fzhud.billiards.net.OnlineMatch;
import dev.fzkc.fzhud.billiards.net.Room;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.Vec3;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The billiards being played here: vs CPU (local only) or online (through the worker, see OnlineMatch). Holds the
 * table, where it stands (each player puts the table in front of themselves; positions on it are the same for
 * both), the CPU's moves, the room, and the lobby-only rule: leaving the lobby pauses everything at once.
 */
public final class BilliardSession {
    private BilliardSession() {}

    public static final KeyBinding KEY = new KeyBinding("ビリヤード メニュー", Keyboard.KEY_NONE, "FzClient");
    public static final String PREFIX = "§8[§bFzClient§8]§r ";

    public enum Mode { NONE, CPU, PRACTICE, ONLINE }

    public static Mode mode = Mode.NONE;
    public static BilliardGame game;
    public static OnlineMatch match;
    /** My room on the worker (null = none). */
    public static Room room;
    public static final List<Invite> invites = new ArrayList<Invite>();
    /** The match ended without the 8 (resign, left, forfeit): no more shots. */
    public static boolean onlineOver;

    public static double originX, originY, originZ;

    static int strikeAge = -1;
    static double strikeX, strikeZ, strikeDirX, strikeDirZ;

    // the other player's aim (online)
    static int remoteAimAge = -1;
    private static double remoteAimX, remoteAimZ;
    static double remoteAimPower;
    private static double shownAimX, shownAimZ, prevShownAimX, prevShownAimZ;

    // CPU
    private static BilliardAI ai;
    private static int cpuAimAge = -1;
    private static double cpuAimFrom, cpuAimTo, cpuAimPower;
    private static BilliardAI.Shot cpuPendingShot;
    private static BilliardAI.Place cpuPendingPlace;
    /** The computer is working out its next move (or has). */
    private static Thought cpuThought;
    private static String cpuPendingKey, cpuSentKey;
    private static int cpuPendingWait, cpuStageTicks, cpuThinkTimer, cpuSentAge;
    private static boolean cpuAimSent;
    private static double cpuSpotX, cpuSpotZ;

    // result card
    public static long resultAt;
    public static String resultTitle = "", resultSub = "";
    public static boolean resultWin;
    /** This session's score against each opponent: {my wins, their wins}. */
    public static final Map<String, int[]> SCORE = new LinkedHashMap<String, int[]>();

    // lobby rule
    private static boolean wasAllowed, sentAway, saidPaused, moduleWas;
    private static long notAllowedSince, allowedSince;

    // network timing
    /** roomActiveAt: the last time the room changed (made, joined, guest in/out, started, ended): idle rooms are left. */
    /** The invite inbox is asked this often while idle in a lobby (invites live 5 min on the worker). */
    private static final long INBOX_MS = 3 * 60_000L;
    private static long nextPollAt, nextInboxAt, overSince, roomActiveAt, moveRetryAt;
    private static boolean polling, needResync, inboxing;
    private static String pendingMove;
    private static int pendingMoveSeq, moveTries;
    private static long aimSentAt;
    private static double sentAimX, sentAimZ, sentAimPower = -1;
    private static String lastDeclined = "";
    private static int lastResultRound = -1;

    public static final class Invite {
        public final String from, name, code;
        public final long at;

        Invite(String from, String name, String code, long at) {
            this.from = from;
            this.name = name;
            this.code = code;
            this.at = at;
        }
    }

    // ------------------------------------------------------------------ basics

    public static String myName() {
        if (mode == Mode.ONLINE && match != null) return match.me();
        Minecraft mc = Minecraft.getMinecraft();
        return mc.thePlayer == null ? "?" : mc.thePlayer.getGameProfile().getName();
    }

    public static boolean hasTable() {
        return game != null;
    }

    public static boolean active() {
        return game != null && BilliardGate.allowed();
    }

    static double worldX(double localX) {
        return originX + localX;
    }

    static double worldZ(double localZ) {
        return originZ + localZ;
    }

    public static void say(String text) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.ingameGUI == null) return;
        mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(PREFIX + text));
        if (mc.gameSettings.chatVisibility == EntityPlayer.EnumChatVisibility.HIDDEN) mc.ingameGUI.setRecordPlaying(text, false);
    }

    static void actionBar(String text) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI != null) mc.ingameGUI.setRecordPlaying(text, false);
    }

    static void title(String title, String sub) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI == null) return;
        mc.ingameGUI.displayTitle(null, null, 5, 40, 10);
        mc.ingameGUI.displayTitle(null, sub, -1, -1, -1);
        mc.ingameGUI.displayTitle(title, null, -1, -1, -1);
    }

    /** The table 3.5 blocks in front of the player (positions on the table are the same for everyone). */
    public static void placeTable() {
        EntityPlayerSP p = Minecraft.getMinecraft().thePlayer;
        if (p == null) return;
        Vec3 look = p.getLookVec();
        double len = Math.max(0.001, Math.sqrt(look.xCoord * look.xCoord + look.zCoord * look.zCoord));
        double centerX = p.posX + look.xCoord / len * 3.5;
        double centerZ = p.posZ + look.zCoord / len * 3.5;
        originX = Math.floor((centerX - 3.0) * 2.0) / 2.0;
        originZ = Math.floor((centerZ - 1.5) * 2.0) / 2.0;
        originY = Math.floor(p.posY) + 0.9;
        BilliardRenderer.resetRotations();
        CpuBody.remove();
    }

    private static boolean refuseHere() {
        if (BilliardGate.allowed()) return false;
        say("§c" + Lang.t(Modules.billiardsEnabled() ? "ロビーでのみ遊べます" : "ビリヤードはオフです（設定 → Billiards）"));
        return true;
    }

    // ------------------------------------------------------------------ starting and ending

    /** vs CPU (practice = no CPU, anyone shoots, no rules). */
    public static void startCpu(boolean practice) {
        if (refuseHere()) return;
        leaveMatchOnly();
        mode = practice ? Mode.PRACTICE : Mode.CPU;
        List<String> players = practice ? Collections.<String>emptyList() : Arrays.asList(myName(), BilliardAI.CPU_NAME);
        game = new BilliardGame(players);
        game.setListener(new Listener());
        ai = new BilliardAI(System.nanoTime(), BilliardAI.noiseFor(Modules.billiardsCpuLevel.get()));
        resetVisuals();
        placeTable();
        resultAt = 0;
        if (!practice) title("§e" + Lang.t("ビリヤード開始"), Lang.t("あなたの番です"));
        say("§7" + Lang.t("台の近くで右クリック長押しで構える → ホイールで強さ → 離して打つ（左クリックでやめる）"));
    }

    /** Re-racks a CPU / practice table where it stands. */
    public static void rerack() {
        if (game == null || mode == Mode.ONLINE) return;
        game.reset(new ArrayList<String>(game.getPlayers()));
        resetVisuals();
        resultAt = 0;
        onlineOver = false;
    }

    /** Give up this match: online through the worker, against the CPU it simply counts as a loss. */
    public static void giveUp() {
        if (game == null || onlineOver || game.getState() == BilliardGame.State.GAME_OVER) return;
        if (mode == Mode.ONLINE) {
            resign();
            return;
        }
        if (mode == Mode.CPU) score(false);
        onlineOver = true;
        BilliardInput.cancel(null);
        if (mode == Mode.CPU) showResult(false, Lang.t("投了しました"));
    }

    /** Whether a match is going on here (the key opens the pause menu then). */
    public static boolean inMatch() {
        return game != null && game.getState() != BilliardGame.State.GAME_OVER && !onlineOver;
    }

    private static void resetVisuals() {
        BilliardRenderer.resetRotations();
        strikeAge = -1;
        remoteAimAge = -1;
        cpuAimAge = -1;
        cpuSentKey = null;
        cpuThinkTimer = 0;
        clearCpuPlan();
        BilliardInput.cancel(null);
    }

    /** Ends what is on the table here (not the room). */
    public static void leaveMatchOnly() {
        if (mode == Mode.ONLINE && match != null && room != null && room.playing() && !onlineOver
                && game.getState() != BilliardGame.State.GAME_OVER) {
            resign();
        }
        endLocal();
    }

    private static void endLocal() {
        game = null;
        match = null;
        mode = Mode.NONE;
        onlineOver = false;
        resetVisuals();
        CpuBody.remove();
    }

    /** Close the table (menu "終了"). Online: leaves the room too. */
    public static void quit() {
        if (mode == Mode.ONLINE || room != null) leaveRoom();
        endLocal();
        resultAt = 0;
    }

    // ------------------------------------------------------------------ input from the player

    static String whyICannotShoot(EntityPlayerSP player) {
        if (onlineOver || mode == Mode.ONLINE && match == null) return Lang.t("この対戦は終わりました");
        if (mode == Mode.ONLINE && match.sentSeq != 0) return Lang.t("送信中…");
        String reason = game.whyCannotShoot(myName());
        if (reason != null) return reason;
        BilliardGame.Ball cue = game.getCueBall();
        double dx = worldX(cue.x) - player.posX;
        double dz = worldZ(cue.z) - player.posZ;
        if (dx * dx + dz * dz > 9.0) return Lang.t("白球にもっと近づいて打とう");
        Vec3 look = player.getLookVec();
        if (look.xCoord * look.xCoord + look.zCoord * look.zCoord < 1.0E-4) return Lang.t("真下を見ていると打てません");
        return null;
    }

    static boolean canPlace() {
        if (game == null || game.getState() != BilliardGame.State.BALL_IN_HAND) return false;
        if (onlineOver || mode == Mode.ONLINE && (match == null || match.sentSeq != 0)) return false;
        return game.canPlaceCueBall(myName());
    }

    static void humanShoot(double dx, double dz, double power) {
        if (game == null) return;
        if (mode == Mode.ONLINE) {
            String body = match.shoot(dx, dz, power);
            if (body == null) return;
            strikeFrom(match.lastStrike);
            sendMove(body, match.sentSeq);
            clearAim();
            return;
        }
        if (game.shoot(myName(), dx, dz, power, 0.0)) strikeLocal(dx, dz);
    }

    static void humanPlace(double x, double z) {
        if (game == null) return;
        if (mode == Mode.ONLINE) {
            String body = match.place(x, z);
            if (body == null) return;
            sendMove(body, match.sentSeq);
            return;
        }
        game.placeCueBall(myName(), x, z);
    }

    private static void strikeLocal(double dx, double dz) {
        BilliardGame.Ball cue = game.getCueBall();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (cue == null || len < 1e-6) return;
        strikeFrom(new double[]{cue.x, cue.z, dx / len, dz / len});
    }

    private static void strikeFrom(double[] s) {
        if (s == null) return;
        strikeX = s[0];
        strikeZ = s[1];
        strikeDirX = s[2];
        strikeDirZ = s[3];
        strikeAge = 0;
    }

    /** While charging (online): my aim for the other player, at most every 1.5 s and only when it changed. */
    static void shareAim(double dx, double dz, double power) {
        if (mode != Mode.ONLINE || match == null || !Modules.billiardsAimShare.get()) return;
        long now = System.currentTimeMillis();
        if (now - aimSentAt < 1500) return;
        boolean turned = dx * sentAimX + dz * sentAimZ < 0.9996;
        boolean powered = Math.abs(power - sentAimPower) > 0.001;
        if (!turned && !powered) return;
        aimSentAt = now;
        sentAimX = dx;
        sentAimZ = dz;
        sentAimPower = power;
        JsonObject b = new JsonObject();
        b.addProperty("dx", Math.round(dx * 1000) / 1000.0);
        b.addProperty("dz", Math.round(dz * 1000) / 1000.0);
        b.addProperty("p", Math.round(power * 100) / 100.0);
        BilliardNet.MAIN.call("/bl/aim", b, null);
    }

    static void clearAim() {
        sentAimPower = -1;
        if (mode != Mode.ONLINE || !Modules.billiardsAimShare.get() || aimSentAt == 0) return;
        aimSentAt = 0;
        JsonObject b = new JsonObject();
        b.addProperty("clear", true);
        BilliardNet.MAIN.call("/bl/aim", b, null);
    }

    // ------------------------------------------------------------------ online: room actions (menu)

    public interface Answer {
        void done(String error);
    }

    private static String err(JsonObject r) {
        if (r == null) return "net";
        String e = BilliardNet.str(r, "error");
        return e;
    }

    public static void createRoom(final Answer a) {
        if (refuseHere()) { if (a != null) a.done("place"); return; }
        BilliardNet.MAIN.call("/bl/create", null, r -> {
            String e = err(r);
            if (e.isEmpty()) {
                room = Room.from(r.getAsJsonObject("room"));
                roomActiveAt = System.currentTimeMillis();
                pollSoon();
            }
            if (a != null) a.done(e);
        });
    }

    public static void joinRoom(String code, final Answer a) {
        if (refuseHere()) { if (a != null) a.done("place"); return; }
        JsonObject b = new JsonObject();
        b.addProperty("code", code);
        BilliardNet.MAIN.call("/bl/join", b, r -> {
            String e = err(r);
            if (e.isEmpty()) {
                room = Room.from(r.getAsJsonObject("room"));
                roomActiveAt = System.currentTimeMillis();
                pollSoon();
                synchronized (invites) {
                    invites.removeIf(i -> i.code.equals(room.code));
                }
            }
            if (a != null) a.done(e);
        });
    }

    public static void invite(String name, final Answer a) {
        JsonObject b = new JsonObject();
        b.addProperty("name", name);
        BilliardNet.MAIN.call("/bl/invite", b, r -> {
            if (a != null) a.done(err(r));
        });
    }

    /** An invite that no longer works (the room is full or gone): out of the list without telling the host. */
    public static void dropInvite(Invite inv) {
        synchronized (invites) {
            invites.remove(inv);
        }
    }

    public static void decline(final Invite inv) {
        synchronized (invites) {
            invites.remove(inv);
        }
        JsonObject b = new JsonObject();
        b.addProperty("from", inv.from);
        BilliardNet.MAIN.call("/bl/decline", b, null);
    }

    public static void leaveRoom() {
        if (room == null) return;
        room = null;
        if (mode == Mode.ONLINE) endLocal();
        BilliardNet.MAIN.call("/bl/leave", null, null);
    }

    /** Host: start the match. Either player after a finished match: rematch. */
    public static void startMatch(boolean rematch, final Answer a) {
        if (refuseHere() || room == null) { if (a != null) a.done(room == null ? "room" : "place"); return; }
        JsonObject b = new JsonObject();
        b.addProperty("state", OnlineMatch.initialState(room.hostName, room.guestName));
        if (rematch) b.addProperty("rematch", true);
        BilliardNet.MAIN.call("/bl/start", b, r -> {
            String e = err(r);
            if (e.isEmpty() && r.has("room") && r.get("room").isJsonObject()) onRoom(Room.from(r.getAsJsonObject("room")), null);
            if (a != null) a.done(e);
        });
    }

    public static void resign() {
        if (room == null || !room.playing()) return;
        BilliardNet.MAIN.call("/bl/resign", null, r -> pollSoon());
        onlineOver = true;
        showResult(false, Lang.t("投了しました"));
    }

    public static void pollSoon() {
        nextPollAt = 0;
    }

    private static void sendMove(String body, int seq) {
        moveRetryAt = 0;
        pendingMove = body;
        pendingMoveSeq = seq;
        moveTries = 0;
        postMove();
    }

    private static void postMove() {
        if (pendingMove == null) return;
        final int seq = pendingMoveSeq;
        JsonObject b = new JsonObject();
        b.addProperty("seq", seq);
        b.addProperty("body", pendingMove);
        moveTries++;
        BilliardNet.MAIN.call("/bl/move", b, r -> {
            if (match == null || match.sentSeq != seq) return;
            String e = err(r);
            if (e.isEmpty() || "seq".equals(e) && BilliardNet.num(r, "seq", -1) == seq) {
                pendingMove = null;
                match.sent(true);
                pollSoon();
            } else if ("slow".equals(e) && moveTries < 4) {
                moveRetryAt = System.currentTimeMillis() + 400;   // the worker wants 300 ms between moves: retried from the tick
            } else if ("net".equals(e) && moveTries < 4) {
                postMove();   // the net waits before trying again
            } else {
                BilliardNet.LOG.info("billiards: move " + seq + " refused (" + e + "), taking the stored table");
                pendingMove = null;
                match.sent(false);
                needResync = true;
                pollSoon();
            }
        });
    }

    private static void sendAway(boolean away) {
        if (room == null) return;
        sentAway = away;
        JsonObject b = new JsonObject();
        b.addProperty("away", away ? 1 : 0);
        BilliardNet.MAIN.call("/bl/away", b, null);
    }

    // ------------------------------------------------------------------ online: answers from the worker

    private static void poll() {
        polling = true;
        JsonObject b = new JsonObject();
        final boolean full = needResync || match == null;
        b.addProperty("since", full ? -1 : match.seq);
        needResync = false;
        BilliardNet.MAIN.call("/bl/poll", b, r -> {
            polling = false;
            if (r == null || r.has("error")) {
                if (r != null && "account".equals(BilliardNet.str(r, "error"))) room = null;
                if (full) needResync = true;
                return;
            }
            readInvites(r.getAsJsonArray("invites"));
            JsonElement re = r.get("room");
            onRoom(re != null && re.isJsonObject() ? Room.from(re.getAsJsonObject()) : null, r.getAsJsonArray("moves"));
        });
    }

    private static void inbox() {
        inboxing = true;
        BilliardNet.MAIN.call("/bl/inbox", null, r -> {
            inboxing = false;
            if (r == null || r.has("error")) return;
            readInvites(r.getAsJsonArray("invites"));
            JsonElement re = r.get("room");
            if (re != null && re.isJsonObject() && room == null) {   // a room from before (reconnected): follow it again
                room = Room.from(re.getAsJsonObject());
                needResync = true;
                pollSoon();
            }
        });
    }

    private static void readInvites(JsonArray a) {
        if (a == null) return;
        long now = System.currentTimeMillis();
        List<Invite> fresh = new ArrayList<Invite>();
        for (JsonElement e : a) {
            JsonObject o = e.getAsJsonObject();
            String code = BilliardNet.str(o, "code");
            if (room != null && code.equals(room.code)) continue;
            fresh.add(new Invite(BilliardNet.str(o, "from"), BilliardNet.str(o, "name"), code, now - BilliardNet.num(o, "age", 0)));
        }
        synchronized (invites) {
            for (Invite i : fresh) {
                boolean known = false;
                for (Invite k : invites) if (k.from.equals(i.from) && k.code.equals(i.code)) known = true;
                if (!known) BilliardInvites.show(i);
            }
            invites.clear();
            invites.addAll(fresh);
        }
    }

    private static void onRoom(Room nr, JsonArray moves) {
        Room before = room;
        room = nr;
        if (nr != null && (before == null || before.hasGuest() != nr.hasGuest() || !before.status.equals(nr.status) || before.round != nr.round)) {
            roomActiveAt = System.currentTimeMillis();
        }
        if (nr != null && !BilliardGate.allowed()) {
            // a late answer after the switch to a game: no titles or chat there, the table is taken again back in the lobby
            needResync = true;
            return;
        }
        if (nr == null) {
            if (mode == Mode.ONLINE && match != null && !onlineOver && game.getState() != BilliardGame.State.GAME_OVER) {
                onlineOver = true;
                score(true);
                showResult(true, Lang.t("相手が部屋を出ました"));
            }
            return;
        }
        if (nr.result.startsWith("declined:") && !nr.result.equals(lastDeclined)) {
            lastDeclined = nr.result;
            say("§7" + Lang.f("{0} が招待を断りました", nr.result.substring(9)));
        }
        if (nr.hasGuest()) {
            if (before != null && !before.hasGuest() && nr.host()) say("§a" + Lang.f("{0} が部屋に入りました", nr.guestName));
        }
        if (nr.playing()) {
            if (match == null || match.round != nr.round) {
                if (nr.state == null) {   // a match I do not have yet: the next poll asks for the table
                    needResync = true;
                    pollSoon();
                    return;
                }
                beginOnline(nr);
            } else if (nr.state != null && nr.seq != match.seq) {
                match.adopt(nr.state, nr.seq);   // asked for (coming back, a gap, a refused move): the stored table
            }
            applyMoves(moves);
            if (!nr.aim.isEmpty() && nr.turn != nr.side) remoteAim(nr.aim);
            overSince = 0;
        } else {
            // the match ended: the winning shot first, then what the worker says
            if (match != null && match.round == nr.round) applyMoves(moves);
            if (match != null && !onlineOver && nr.winner() >= 0 && lastResultRound != match.round) {
                String why = nr.reason();
                if (!"win".equals(why)) {
                    onlineOver = true;
                    lastResultRound = match.round;
                    boolean won = nr.winner() == nr.side;
                    score(won);
                    showResult(won, Lang.t("resign".equals(why) ? (won ? "相手が投了しました" : "投了しました")
                            : "leave".equals(why) ? "相手が部屋を出ました" : "forfeit".equals(why) ? "不戦勝" : "相手が切断しました"));
                } else if (game.getState() != BilliardGame.State.GAME_OVER) {
                    // the winning shot is not on my table (missed moves): take the end table
                    if (nr.state != null) match.adopt(nr.state, nr.seq);
                    onlineOver = true;
                }
            }
            if ("over".equals(nr.status) && overSince == 0) overSince = System.currentTimeMillis();
            if ("open".equals(nr.status) && match != null && game.getState() != BilliardGame.State.GAME_OVER) onlineOver = true;
        }
    }

    private static void applyMoves(JsonArray moves) {
        if (moves == null || match == null) return;
        for (JsonElement e : moves) {
            JsonObject m = e.getAsJsonObject();
            int seq = BilliardNet.num(m, "seq", 0);
            if (!match.apply(seq, BilliardNet.num(m, "side", 0), BilliardNet.str(m, "body"))) {
                needResync = true;   // a gap (or a move my table cannot read): take the stored table next poll
                pollSoon();
                return;
            }
            if (match.lastStrike != null && seq == match.seq) {
                strikeFrom(match.lastStrike);
                match.lastStrike = null;
                remoteAimAge = -1;
            }
        }
    }

    private static void beginOnline(Room nr) {
        endLocal();
        match = new OnlineMatch(nr.hostName, nr.guestName, nr.side, nr.state, nr.seq, nr.round, new Listener());
        match.log = BilliardNet.LOG::info;
        game = match.game;
        mode = Mode.ONLINE;
        onlineOver = false;
        resultAt = 0;
        overSince = 0;
        placeTable();
        if (nr.seq == 0) {
            title("§e" + Lang.t("ビリヤード開始"), match.myTurn() ? Lang.t("あなたの番です") : Lang.f("{0}の番です", nr.otherName()));
            say("§a" + Lang.t("8 ボール対戦") + " §f" + nr.hostName + " vs " + nr.guestName);
        }
        closeOurScreens();
    }

    private static void remoteAim(String aim) {
        String[] p = aim.split(",");
        if (p.length != 3) return;
        try {
            double ax = Double.parseDouble(p[0]), az = Double.parseDouble(p[1]);
            double alen = Math.sqrt(ax * ax + az * az);
            if (alen < 1e-4) return;
            boolean fresh = remoteAimAge < 0;
            remoteAimX = ax / alen;
            remoteAimZ = az / alen;
            remoteAimPower = Double.parseDouble(p[2]);
            remoteAimAge = 0;
            if (fresh) {
                shownAimX = prevShownAimX = remoteAimX;
                shownAimZ = prevShownAimZ = remoteAimZ;
            }
        } catch (NumberFormatException ignored) {
        }
    }

    // ------------------------------------------------------------------ results

    static void showResult(boolean won, String sub) {
        resultWin = won;
        resultTitle = Lang.t(won ? "勝ち！" : "負け…");
        resultSub = sub == null ? "" : sub;
        resultAt = System.currentTimeMillis();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen == null && BilliardGate.allowed()) mc.displayGuiScreen(new BilliardResultScreen(null));
    }

    private static void score(boolean won) {
        String other = mode == Mode.ONLINE && room != null ? room.otherName() : BilliardAI.CPU_NAME;
        int[] s = SCORE.get(other);
        if (s == null) SCORE.put(other, s = new int[2]);
        s[won ? 0 : 1]++;
    }

    public static int[] scoreNow() {
        String other = mode == Mode.ONLINE && room != null ? room.otherName() : mode == Mode.CPU ? BilliardAI.CPU_NAME : null;
        return other == null ? null : SCORE.get(other);
    }

    /** Rematch (result card / pause menu). */
    public static void again() {
        if (mode == Mode.ONLINE) startMatch(true, null);
        else if (game != null) rerack();
    }

    // ------------------------------------------------------------------ every tick

    public static void onClientTick() {
        Minecraft mc = Minecraft.getMinecraft();
        long now = System.currentTimeMillis();
        boolean on = Modules.billiardsEnabled();
        if (on && !moduleWas) dev.fzkc.fzhud.stats.Stats.locateAgain();
        moduleWas = on;

        while (KEY.isPressed()) {
            if (mc.thePlayer == null || mc.currentScreen != null) continue;
            if (refuseHere()) continue;
            if (inMatch()) mc.displayGuiScreen(new BilliardPauseScreen(null));
            else if (game != null && (game.getState() == BilliardGame.State.GAME_OVER || onlineOver) && resultAt != 0) mc.displayGuiScreen(new BilliardResultScreen(null));
            else mc.displayGuiScreen(new BilliardMenuScreen(null));
        }

        if (mc.theWorld == null || mc.thePlayer == null) {
            wasAllowed = false;
            return;
        }
        boolean allowed = BilliardGate.allowed();
        gate(mc, allowed, now);
        if (allowed) {
            if (allowedSince == 0) allowedSince = now;
        } else {
            allowedSince = 0;
        }
        if (allowed && game != null && !mc.isGamePaused()) {
            game.tick();
            if (match != null) match.afterTick();
            BilliardRenderer.updateRotations(game);
            if (strikeAge >= 0 && ++strikeAge > 10) strikeAge = -1;
            tickRemoteAim();
            if (cpuAimAge >= 0 && ++cpuAimAge > 600) cpuAimAge = -1;
            driveCpu();
        } else if (!allowed) {
            CpuBody.remove();
        }
        if (moveRetryAt != 0 && now >= moveRetryAt) {
            moveRetryAt = 0;
            postMove();
        }
        network(now, allowed);
    }

    /** The lobby rule: closes and pauses everything the moment this is no longer a lobby. */
    private static void gate(Minecraft mc, boolean allowed, long now) {
        boolean anything = game != null || room != null;
        if (wasAllowed && !allowed) {
            closeOurScreens();
            BilliardInput.cancel(null);
            CpuBody.remove();
            notAllowedSince = now;
        }
        if (!allowed && anything && !saidPaused && notAllowedSince != 0) {
            // right after a world change it is not known yet where this is: a lobby to lobby move must not count
            boolean known = !BilliardGate.unknown() || now - notAllowedSince > 8000;
            if (known && Modules.billiardsEnabled()) {
                saidPaused = true;
                if (room != null && !sentAway) sendAway(true);
                say("§7" + Lang.t("ビリヤードを一時停止しました（ゲーム中は遊べません）"));
            }
        }
        if (!wasAllowed && allowed) {
            notAllowedSince = 0;
            if (sentAway) sendAway(false);
            if (game != null) {
                placeTable();
                if (mode == Mode.ONLINE) {
                    needResync = true;
                    pollSoon();
                }
                if (saidPaused) say("§a" + Lang.t("ビリヤードを再開しました"));
            }
            saidPaused = false;
        }
        wasAllowed = allowed;
    }

    static void closeOurScreens() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen instanceof BilliardScreen) mc.displayGuiScreen(null);
    }

    private static void network(long now, boolean allowed) {
        BilliardNet net = BilliardNet.MAIN;
        if (net.offline || !BilliardGate.onlineAllowed()) return;
        if (room != null || mode == Mode.ONLINE) {
            if (polling || now < nextPollAt) return;
            if (!allowed) return;
            long gap;
            if (room != null && room.playing() && match != null && !onlineOver) {
                gap = match.waitingForOther() ? 1000 : 4000;
            } else if (room != null && ("over".equals(room.status) || onlineOver && match != null)) {
                // a finished match (or a win by forfeit): a rematch can start for 2 min, then the room is left
                long since = Math.max(overSince, roomActiveAt);
                if (since != 0 && now - since > 120_000) {
                    leaveRoom();
                    return;
                }
                gap = 3000;
            } else {
                gap = Minecraft.getMinecraft().currentScreen instanceof BilliardScreen ? 2000 : 5000;
                if (room != null && !room.playing() && roomActiveAt != 0 && now - roomActiveAt > 10 * 60_000) {
                    say("§7" + Lang.t(room.hasGuest() ? "対戦が始まらなかったので部屋を閉じました" : "だれも来なかったので部屋を閉じました"));
                    leaveRoom();
                    return;
                }
            }
            nextPollAt = now + gap;
            poll();
            return;
        }
        // no room: only the invite inbox, every 3 min (worker load: every FzClient player in a lobby asks), after 10 s in a lobby, when invites are on
        if (!Modules.billiardsInvites.get() || inboxing || allowedSince == 0 || now - allowedSince < 10_000 || now < nextInboxAt) return;
        nextInboxAt = now + INBOX_MS;
        net.invites = true;
        inbox();
    }

    /** /fz billiards: the pause menu in a match, else the billiards menu (opened once the chat has closed). */
    public static void openMenuFromCommand() {
        if (refuseHere()) return;
        net.minecraft.client.gui.GuiScreen s;
        if (inMatch()) s = new BilliardPauseScreen(null);
        else if (room != null) s = new dev.fzkc.fzhud.billiards.gui.BilliardRoomScreen(null);
        else s = new BilliardMenuScreen(null);
        dev.fzkc.fzhud.stats.StatsCommand.pendingScreen = s;
    }

    /** The menu was opened: make the session now, look for invites. */
    public static void menuOpened() {
        if (!BilliardGate.onlineAllowed() || BilliardNet.MAIN.offline) return;
        if (room != null) pollSoon();
        else if (!inboxing) {
            nextInboxAt = System.currentTimeMillis() + INBOX_MS;
            inbox();
        }
    }

    /** "招待を受け取る" changed. */
    public static void invitesChanged(boolean on) {
        BilliardNet.MAIN.invites = on;
        if (!BilliardNet.MAIN.hasSession()) return;
        JsonObject b = new JsonObject();
        b.addProperty("invites", on);
        BilliardNet.MAIN.call("/bl/settings", b, null);
    }

    public static void onDisconnect() {
        if (room != null) {
            JsonObject b = new JsonObject();
            b.addProperty("away", 1);
            BilliardNet.MAIN.call("/bl/away", b, null);
        }
        room = null;
        endLocal();
        CpuBody.forget();
        BilliardInvites.clear();
        synchronized (invites) {
            invites.clear();
        }
        wasAllowed = false;
        sentAway = false;
        saidPaused = false;
        polling = false;
        inboxing = false;
        moveRetryAt = 0;
        pendingMove = null;
        resultAt = 0;
    }

    // ------------------------------------------------------------------ the other player's aim, and the CPU

    private static void tickRemoteAim() {
        if (remoteAimAge < 0) return;
        if (++remoteAimAge > 300 || match == null || match.myTurn()) {
            remoteAimAge = -1;
            return;
        }
        prevShownAimX = shownAimX;
        prevShownAimZ = shownAimZ;
        double nx = shownAimX + (remoteAimX - shownAimX) * 0.35;
        double nz = shownAimZ + (remoteAimZ - shownAimZ) * 0.35;
        double nl = Math.sqrt(nx * nx + nz * nz);
        if (nl < 1.0E-4) {
            nx = remoteAimX;
            nz = remoteAimZ;
            nl = 1.0;
        }
        shownAimX = nx / nl;
        shownAimZ = nz / nl;
    }

    private static double[] cpuAim(float partialTick) {
        if (game == null || cpuAimAge < 0 || game.getState() != BilliardGame.State.READY || !BilliardAI.CPU_NAME.equals(game.getCurrentPlayer())) return null;
        double t = cpuAimAge + partialTick;
        double turn = easeOutBack(clamp01(t / 18.0));
        double angle = cpuAimFrom + (cpuAimTo - cpuAimFrom) * turn;
        double pull = easeInOut(clamp01((t - 12.0) / 22.0));
        double power = cpuAimPower * pull;
        if (t > 34.0) power += Math.sin((t - 34.0) * 0.35) * 0.015;
        return new double[]{Math.cos(angle), Math.sin(angle), Math.max(0.0, power)};
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }

    private static double easeInOut(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double easeOutBack(double t) {
        double c = 1.3;
        double u = t - 1.0;
        return 1.0 + (c + 1.0) * u * u * u + c * u * u;
    }

    /** The aim to draw for whoever is shooting but not me: the CPU's, or the other player's. */
    static double[] remoteAim(float partialTick) {
        double[] cpu = cpuAim(partialTick);
        if (cpu != null) return cpu;
        if (game == null || remoteAimAge < 0 || game.getState() != BilliardGame.State.READY || match == null || match.myTurn()) return null;
        EntityPlayer shooter = shooter();
        if (shooter != null && shooter != Minecraft.getMinecraft().thePlayer) {
            Vec3 look = shooter.getLook(partialTick);
            double len2 = Math.sqrt(look.xCoord * look.xCoord + look.zCoord * look.zCoord);
            if (len2 > 0.001) return new double[]{look.xCoord / len2, look.zCoord / len2, remoteAimPower};
        }
        double x = prevShownAimX + (shownAimX - prevShownAimX) * partialTick;
        double z = prevShownAimZ + (shownAimZ - prevShownAimZ) * partialTick;
        double len = Math.sqrt(x * x + z * z);
        return len < 1.0E-4 ? null : new double[]{x / len, z / len, remoteAimPower};
    }

    /** The player holding the cue right now, when they are in this world (the other player may be elsewhere). */
    static EntityPlayer shooter() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || game == null) return null;
        if (BilliardInput.isCharging()) return mc.thePlayer;
        if (game.getState() != BilliardGame.State.READY) return null;
        if (cpuAimAge >= 0 && BilliardAI.CPU_NAME.equals(game.getCurrentPlayer())) {
            CpuBody.Body b = CpuBody.get();
            return b == null ? null : b.entity;
        }
        if (remoteAimAge >= 0 && match != null && !match.myTurn()) {
            String name = game.getCurrentPlayer();
            for (EntityPlayer p : mc.theWorld.playerEntities) {
                if (p.getGameProfile().getName().equals(name) && !CpuBody.isBody(p)) return p;
            }
        }
        return null;
    }

    static boolean isCpuThinking() {
        return game != null && mode == Mode.CPU && BilliardAI.CPU_NAME.equals(game.getCurrentPlayer())
                && (game.getState() == BilliardGame.State.READY || game.getState() == BilliardGame.State.BALL_IN_HAND);
    }

    private static void driveCpu() {
        updateCpuBody();
        if (mode != Mode.CPU || ai == null || !isCpuThinking()) {
            cpuThinkTimer = 0;
            clearCpuPlan();
            return;
        }
        String key = game.getShotCount() + ":" + game.getState();
        if (cpuPendingShot == null && cpuPendingPlace == null) {
            if (key.equals(cpuSentKey) && ++cpuSentAge < 200) return;
            // dozens of shots are tried to their end: on a thread of its own, used after the usual second
            if (cpuThought == null || !cpuThought.key.equals(key)) cpuThought = Thought.start(ai, game, key);
            if (++cpuThinkTimer < 20 || !cpuThought.done) return;
            cpuThinkTimer = 0;
            Thought t = cpuThought;
            cpuThought = null;
            planCpuMove(key, t);
        }
        if (!key.equals(cpuPendingKey)) {
            clearCpuPlan();
            return;
        }
        CpuBody.Body body = CpuBody.get();
        if (!cpuAimSent) {
            boolean there = body == null || CpuBody.walkToward(body, cpuSpotX, cpuSpotZ, 0.2);
            if (!there && ++cpuStageTicks > 100) {
                CpuBody.warp(body, cpuSpotX, cpuSpotZ);
                there = true;
            }
            if (body != null) CpuBody.apply(body);
            if (!there) return;
        }
        if (cpuPendingPlace != null) {
            game.placeCueBall(BilliardAI.CPU_NAME, cpuPendingPlace.x, cpuPendingPlace.z);
        } else {
            if (!cpuAimSent) {
                cpuAimSent = true;
                cpuPendingWait = 0;
                BilliardAI.Shot s = cpuPendingShot;
                if (s.dirX * s.dirX + s.dirZ * s.dirZ > 1.0E-8) {
                    cpuAimTo = Math.atan2(s.dirZ, s.dirX);
                    cpuAimFrom = cpuAimTo + (game.getShotCount() % 2 == 0 ? 0.6 : -0.6);
                    cpuAimPower = Math.max(0.05, Math.min(1.0, s.power));
                    cpuAimAge = 0;
                }
                return;
            }
            if (++cpuPendingWait < 50) return;
            BilliardAI.Shot shot = cpuPendingShot;
            cpuAimAge = -1;
            if (game.shoot(BilliardAI.CPU_NAME, shot.dirX, shot.dirZ, shot.power, 0.0)) strikeLocal(shot.dirX, shot.dirZ);
        }
        cpuSentKey = key;
        cpuSentAge = 0;
        clearCpuPlan();
    }

    /** One decision of the computer, worked out on a copy of the table. */
    private static final class Thought {
        final String key;
        BilliardAI.Place place;
        BilliardAI.Shot shot;
        volatile boolean done;

        private Thought(String key) { this.key = key; }

        static Thought start(final BilliardAI ai, BilliardGame game, String key) {
            final Thought t = new Thought(key);
            final BilliardGame table = game.copy();
            Thread th = new Thread(() -> {
                try {
                    if (table.getState() == BilliardGame.State.BALL_IN_HAND) t.place = ai.choosePlace(table);
                    else t.shot = ai.chooseShot(table);
                } catch (Throwable e) {
                    System.err.println("[FzClient] Billiards: the computer could not decide: " + e);
                }
                t.done = true;
            }, "FzClient-BilliardCpu");
            th.setDaemon(true);
            th.setPriority(Thread.MIN_PRIORITY);
            th.start();
            return t;
        }
    }

    private static void clearCpuPlan() {
        cpuThought = null;
        cpuPendingShot = null;
        cpuPendingPlace = null;
        cpuPendingKey = null;
        cpuAimSent = false;
    }

    private static void planCpuMove(String key, Thought thought) {
        double fromX, fromZ, dirX, dirZ;
        cpuStageTicks = 0;
        cpuAimSent = false;
        cpuPendingKey = key;
        if (game.getState() == BilliardGame.State.BALL_IN_HAND) {
            cpuPendingPlace = thought.place != null ? thought.place : new BilliardAI.Place(1.5, 1.5);
            fromX = cpuPendingPlace.x;
            fromZ = cpuPendingPlace.z;
            dirX = fromX - 3.0;
            dirZ = fromZ - 1.5;
        } else {
            cpuPendingShot = thought.shot != null ? thought.shot : new BilliardAI.Shot(1.0, 0.0, 0.5);
            BilliardGame.Ball cue = game.getCueBall();
            fromX = cue.x;
            fromZ = cue.z;
            dirX = -cpuPendingShot.dirX;
            dirZ = -cpuPendingShot.dirZ;
        }
        double len = Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (len < 1.0E-4) {
            dirX = -1.0;
            dirZ = 0.0;
            len = 1.0;
        }
        dirX /= len;
        dirZ /= len;
        double t;
        for (t = 0.3; t < 8.0; t += 0.05) {
            double px = fromX + dirX * t;
            double pz = fromZ + dirZ * t;
            if (px < -0.55 || px > 6.55 || pz < -0.55 || pz > 3.55) break;
        }
        double spotX = fromX + dirX * t;
        double spotZ = fromZ + dirZ * t;
        if (t > 2.4) {
            spotZ = dirZ > 0.0 || dirZ == 0.0 && fromZ > 1.5 ? 3.55 : -0.55;
            spotX = Math.max(-0.3, Math.min(6.3, fromX + dirX * 1.2));
        }
        cpuSpotX = worldX(spotX);
        cpuSpotZ = worldZ(spotZ);
    }

    private static void updateCpuBody() {
        Minecraft mc = Minecraft.getMinecraft();
        boolean wanted = game != null && mode == Mode.CPU && Modules.billiardsCpuBody.get() && mc.theWorld != null;
        CpuBody.Body body = CpuBody.get();
        if (!wanted) {
            if (body != null) CpuBody.remove();
            return;
        }
        if (body == null) {
            // the original stood the CPU at the near end, which is where the player stands after
            // placing the table: it appeared inside the camera. Use whichever end is farther away.
            double x = worldX(-0.8);
            float yaw = -90.0f;
            if (mc.thePlayer != null && mc.thePlayer.getDistanceSq(x, mc.thePlayer.posY, worldZ(1.5)) < mc.thePlayer.getDistanceSq(worldX(6.8), mc.thePlayer.posY, worldZ(1.5))) {
                x = worldX(6.8);
                yaw = 90.0f;
            }
            double z = worldZ(1.5);
            body = CpuBody.spawn(BilliardAI.CPU_NAME, x, CpuBody.groundNear(mc, x, z, originY - 1.0), z, yaw);
            if (body == null) return;
        }
        double[] aim = cpuAim(1.0f);
        if (aim != null) {
            body.yaw = (float) (Math.toDegrees(Math.atan2(aim[1], aim[0])) - 90.0);
            body.pitch = 35.0f;
            body.entity.setSneaking(true);
            CpuBody.apply(body);
        } else if (cpuPendingShot == null && cpuPendingPlace == null) {
            BilliardGame.Ball cue = game.getCueBall();
            if (cue != null) CpuBody.face(body, worldX(cue.x), worldZ(cue.z));
            body.pitch = 20.0f;
            body.entity.setSneaking(false);
            CpuBody.apply(body);
        } else {
            body.entity.setSneaking(false);
        }
    }

    // ------------------------------------------------------------------ what the game says

    static final class Listener implements BilliardGame.Listener {
        @Override
        public void message(String text) {
            say(text);
        }

        @Override
        public void title(String playerName, String title, String subtitle) {
            if (playerName != null && !playerName.equals(myName())) return;
            BilliardSession.title(title, subtitle);
        }

        @Override
        public void sound(BilliardGame.Sound sound, double x, double z, float volume) {
            Minecraft mc = Minecraft.getMinecraft();
            if (!Modules.billiardsSounds.get() || mc.theWorld == null || !BilliardGate.allowed()) return;
            String event;
            float pitch;
            switch (sound) {
                case CUE_HIT: event = "dig.wood"; pitch = 1.4f; break;
                case BALL_HIT: event = "random.click"; pitch = 1.8f; break;
                case CUSHION: event = "dig.cloth"; pitch = 1.2f; break;
                default: event = "random.wood_click"; pitch = 1.6f; break;
            }
            mc.theWorld.playSound(worldX(x), originY, worldZ(z), event, volume, pitch, false);
        }

        @Override
        public void gameOver(List<String> winners) {
            if (game == null || game.isPractice()) return;
            boolean won = winners.contains(myName());
            if (mode == Mode.ONLINE && match != null) {
                if (lastResultRound == match.round) return;
                lastResultRound = match.round;
            }
            score(won);
            showResult(won, null);
        }
    }

    /** Ticks of the CPU's aim animation (the renderer and the HUD). */
    static String cpuState() {
        return isCpuThinking() ? Lang.t("CPUが考え中…") : null;
    }
}
