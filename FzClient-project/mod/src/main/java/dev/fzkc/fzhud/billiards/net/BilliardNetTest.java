package dev.fzkc.fzhud.billiards.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.fzkc.fzhud.billiards.game.BilliardAI;
import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.billiards.game.Snap;
import dev.fzkc.fzhud.integration.FzUsers;

import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Dev check "bilnet": two made-up players play whole matches against each other through a local test worker
 * (-Dfzclient.endpoint=http://127.0.0.1:8787, the harness with a fake Mojang that takes serverId "dead"+uuid),
 * each one's CPU playing its own turns, with the real BilliardNet / OnlineMatch code. After every move both tables
 * must be the same; a table spoiled on purpose must be put right; a player who stops polling must lose.
 */
public final class BilliardNetTest {
    private BilliardNetTest() {}

    private static int pass, fail;
    private static final StringBuilder out = new StringBuilder();

    private static void ok(boolean c, String what) {
        if (c) pass++;
        else {
            fail++;
            BilliardNet.LOG.info("bilnet FAIL " + what);
        }
    }

    private static final class Client {
        final String name;
        final BilliardNet net;
        final ConcurrentLinkedQueue<Runnable> inbox = new ConcurrentLinkedQueue<Runnable>();
        OnlineMatch match;
        BilliardAI ai;
        int side;

        Client(String name, String hex) {
            this.name = name;
            UUID id = new UUID(Long.parseUnsignedLong(hex.substring(0, 16), 16), Long.parseUnsignedLong(hex.substring(16), 16));
            net = new BilliardNet(name, id);
            net.inbox = inbox;
        }

        /** One call, waiting for its answer. */
        JsonObject call(String path, JsonObject body) throws InterruptedException {
            final JsonObject[] box = new JsonObject[1];
            final boolean[] done = new boolean[1];
            net.call(path, body, r -> {
                box[0] = r;
                done[0] = true;
            });
            long until = System.currentTimeMillis() + 20000;
            while (!done[0] && System.currentTimeMillis() < until) {
                Runnable r = inbox.poll();
                if (r != null) r.run();
                else Thread.sleep(5);
            }
            return box[0];
        }

        Room poll(int since, JsonArray[] moves) throws InterruptedException {
            JsonObject b = new JsonObject();
            b.addProperty("since", since);
            JsonObject r = call("/bl/poll", b);
            if (r == null || r.has("error") || !r.has("room") || !r.get("room").isJsonObject()) return null;
            if (moves != null) moves[0] = r.getAsJsonArray("moves");
            return Room.from(r.getAsJsonObject("room"));
        }

        /** Takes the moves since my last one (the same work the game does on its poll). */
        void catchUp() throws InterruptedException {
            JsonArray[] mv = new JsonArray[1];
            Room room = poll(match.seq, mv);
            if (room == null) return;
            if (room.state != null && room.seq != match.seq) match.adopt(room.state, room.seq);
            for (JsonElement e : mv[0]) {
                JsonObject m = e.getAsJsonObject();
                if (!match.apply(BilliardNet.num(m, "seq", 0), BilliardNet.num(m, "side", 0), BilliardNet.str(m, "body"))) {
                    Room full = poll(-1, null);
                    if (full != null && full.state != null) match.adopt(full.state, full.seq);
                    break;
                }
            }
        }
    }

    private static final BilliardGame.Listener QUIET = new BilliardGame.Listener() {
        @Override public void message(String text) {}
        @Override public void title(String p, String t, String s) {}
        @Override public void sound(BilliardGame.Sound s, double x, double z, float v) {}
    };

    /** Clock of the harness (a test-only route of the harness server, not of the worker). */
    private static void advance(long ms) throws Exception {
        JsonObject b = new JsonObject();
        b.addProperty("add", ms);
        FzUsers.post("/__clock", b);
    }

    public static String run() {
        pass = 0;
        fail = 0;
        try {
            Client a = new Client("BilHost", "ab000000000000000000000000000001");
            Client b = new Client("BilGuest", "ab000000000000000000000000000002");
            JsonObject r = a.call("/bl/create", null);
            ok(r != null && r.has("code"), "create " + r);
            String code = BilliardNet.str(r, "code");
            JsonObject j = new JsonObject();
            j.addProperty("code", code);
            r = b.call("/bl/join", j);
            ok(r != null && r.has("room"), "join " + r);
            int desyncBefore = 0;
            for (int round = 1; round <= 3; round++) {
                JsonObject st = new JsonObject();
                st.addProperty("state", OnlineMatch.initialState("BilHost", "BilGuest"));
                if (round > 1) st.addProperty("rematch", true);
                r = (round == 2 ? b : a).call("/bl/start", st);   // round 2 is started by the guest (rematch)
                ok(r != null && r.has("room"), "start round " + round + " " + r);
                for (Client c : new Client[]{a, b}) {
                    Room room = c.poll(-1, null);
                    c.side = room.side;
                    c.match = new OnlineMatch(room.hostName, room.guestName, room.side, room.state, room.seq, room.round, QUIET);
                    c.ai = new BilliardAI(round * 31L + room.side, BilliardAI.noiseFor(1));
                }
                ok(a.match.game.hash() == b.match.game.hash(), "same rack round " + round);
                int moves = 0;
                boolean spoiled = false;
                while (a.match.game.getState() != BilliardGame.State.GAME_OVER && moves < 400) {
                    Client me = a.match.myTurn() ? a : b.match.myTurn() ? b : null;
                    if (me == null) {
                        ok(false, "nobody's turn at move " + moves);
                        break;
                    }
                    Client other = me == a ? b : a;
                    BilliardGame g = me.match.game;
                    String body;
                    if (g.getState() == BilliardGame.State.BALL_IN_HAND) {
                        BilliardAI.Place p = me.ai.choosePlace(g);
                        body = me.match.place(p.x, p.z);
                    } else {
                        BilliardAI.Shot s = me.ai.chooseShot(g);
                        body = me.match.shoot(s.dirX, s.dirZ, s.power);
                    }
                    if (body == null) {
                        ok(false, "no move from " + me.name + " at " + moves);
                        break;
                    }
                    Thread.sleep(320);   // the worker takes one move per player every 300 ms
                    JsonObject mv = new JsonObject();
                    mv.addProperty("seq", me.match.sentSeq);
                    mv.addProperty("body", body);
                    r = me.call("/bl/move", mv);
                    boolean took = r != null && !r.has("error");
                    ok(took, "move " + (moves + 1) + " taken " + r);
                    me.match.sent(took);
                    // the shooter's balls roll in its game; the other one plays the same shot from the worker
                    for (int t = 0; t < 40 && me.match.game.getState() == BilliardGame.State.MOVING; t++) {
                        me.match.game.tick();
                        me.match.afterTick();
                    }
                    me.match.settle();
                    other.catchUp();
                    if (!spoiled && round == 2 && moves >= 3 && other.match.game.getState() == BilliardGame.State.MOVING) {
                        // a table that went wrong while the balls roll: put right when they stop
                        spoiled = true;
                        desyncBefore = other.match.desyncFixed;
                        BilliardGame.Ball ball = other.match.game.getBalls().get(other.match.game.getBalls().size() - 1);
                        ball.x += 0.37;
                    }
                    for (int t = 0; t < 30 && other.match.game.getState() == BilliardGame.State.MOVING; t++) {
                        other.match.game.tick();
                        other.match.afterTick();
                    }
                    other.match.settle();
                    moves++;
                    ok(a.match.game.hash() == b.match.game.hash() && a.match.seq == b.match.seq,
                            "same table after move " + moves + " round " + round);
                }
                if (round == 2) ok(spoiled && b.match.desyncFixed + a.match.desyncFixed > desyncBefore, "spoiled table put right (desync fixed)");
                ok(a.match.game.getState() == BilliardGame.State.GAME_OVER && b.match.game.getState() == BilliardGame.State.GAME_OVER,
                        "round " + round + " over after " + moves + " moves");
                Room ra = a.poll(a.match.seq, null);
                ok(ra != null && "over".equals(ra.status) && ra.winner() == a.match.game.getWinner(), "worker says over, same winner round " + round);
                out.append(" round").append(round).append('=').append(moves).append("moves");
            }
            // B stops polling: after 90 s A wins by forfeit
            JsonObject st = new JsonObject();
            st.addProperty("state", OnlineMatch.initialState("BilHost", "BilGuest"));
            a.call("/bl/start", st);
            a.poll(-1, null);
            b.poll(-1, null);
            advance(50_000);
            a.poll(0, null);
            advance(50_000);
            Room ra = a.poll(0, null);
            ok(ra != null && "w:0:forfeit".equals(ra.result) && !ra.hasGuest(), "forfeit after 100 s without polls: " + (ra == null ? null : ra.result));
            a.call("/bl/leave", null);
            Room rb = b.poll(0, null);
            ok(rb == null, "B is out of the room");
        } catch (Throwable e) {
            ok(false, "threw " + e);
            BilliardNet.LOG.info("bilnet", e);
        }
        String s = "bilnet: " + pass + " passed, " + fail + " failed" + out;
        BilliardNet.LOG.info(s);
        return s;
    }

    static int hash(String state) {
        Snap s = Snap.decode(state);
        return s == null ? 0 : s.hash();
    }
}
