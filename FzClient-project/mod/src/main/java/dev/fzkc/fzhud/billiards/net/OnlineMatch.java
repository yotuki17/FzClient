package dev.fzkc.fzhud.billiards.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.billiards.game.Snap;

import java.util.Arrays;
import java.util.Locale;

/**
 * One online match as this player sees it (no Minecraft here: two of these can play each other in a test).
 *
 * The shooter's game decides: it plays the shot on a copy to rest and sends the inputs plus the table afterwards
 * (post) and its hash. Everyone (the shooter too) plays the same rounded inputs on their own table for the
 * animation, and once the balls stop the table is set to post exactly, so every shot starts from the same numbers
 * on both sides; a different result is fixed there without a sound ("desync fixed" in the log).
 */
public final class OnlineMatch {
    public final BilliardGame game;
    public final int mySide;
    public final String[] names;
    public final int round;
    /** Last move applied (own moves count once the worker took them). */
    public int seq;
    /** The table after the last move (what a shot that does not match starts from). */
    private String lastPost;
    /** The table the moving balls must end at, and its hash. */
    private String pendingPost;
    private int pendingHash;
    private int pendingSeq;
    /** Own move sent and not answered yet: its seq (0 = none). */
    public int sentSeq;
    public int desyncFixed;
    /** Set by apply(): the last move was a shot (for the cue strike animation). */
    public double[] lastStrike;
    public Log log = new Log() {
        @Override public void info(String s) {}
    };

    public interface Log {
        void info(String s);
    }

    public OnlineMatch(String hostName, String guestName, int mySide, String state, int seq, int round, BilliardGame.Listener listener) {
        this.names = new String[]{hostName, guestName};
        this.mySide = mySide;
        this.round = round;
        this.game = new BilliardGame(Arrays.asList(hostName, guestName));
        Snap s = Snap.decode(state);
        if (s != null) game.restore(s);
        else game.setCurrentPlayer(guestName);
        game.setListener(listener);
        this.seq = seq;
        this.lastPost = s != null ? state : game.snapshot().encode();
    }

    /** The rack every match starts from: the guest (player 2) breaks. */
    public static String initialState(String hostName, String guestName) {
        BilliardGame g = new BilliardGame(Arrays.asList(hostName, guestName));
        g.setCurrentPlayer(guestName);
        return g.snapshot().encode();
    }

    public String me() {
        return names[mySide];
    }

    public int sideOf(String name) {
        return names[1].equals(name) ? 1 : 0;
    }

    public int turnSide() {
        String c = game.getCurrentPlayer();
        return c == null ? -1 : sideOf(c);
    }

    public boolean myTurn() {
        return me().equals(game.getCurrentPlayer()) && game.getState() != BilliardGame.State.GAME_OVER;
    }

    /** Waiting for the other player (their turn, or my sent move still on its way). */
    public boolean waitingForOther() {
        return !myTurn() || game.getState() == BilliardGame.State.MOVING || sentSeq != 0;
    }

    public static double r5(double v) {
        return Double.parseDouble(String.format(Locale.ROOT, "%.5f", v));
    }

    private static String s5(double v) {
        return String.format(Locale.ROOT, "%.5f", v);
    }

    /** Ends the moving balls and sets the table to the expected result. */
    public void settle() {
        if (game.getState() == BilliardGame.State.MOVING) game.fastForward();
        canonical();
    }

    /** Called every tick after game.tick(): once the balls stopped, the table becomes the sent result exactly. */
    public void afterTick() {
        if (pendingPost != null && game.getState() != BilliardGame.State.MOVING) canonical();
    }

    private void canonical() {
        if (pendingPost == null) return;
        Snap s = Snap.decode(pendingPost);
        int h = game.hash();
        if (h != pendingHash) {
            desyncFixed++;
            log.info("billiards desync fixed seq=" + pendingSeq);
        }
        if (s != null) game.restore(s);
        pendingPost = null;
    }

    /**
     * My shot: the move to send (JSON text), or null when I cannot shoot now. The shot is also started on my table.
     * The caller sends it as seq + 1.
     */
    public String shoot(double dx, double dz, double power) {
        settle();
        if (game.whyCannotShoot(me()) != null || sentSeq != 0) return null;
        double rx = r5(dx), rz = r5(dz), rp = r5(power);
        int pre = game.hash();
        BilliardGame copy = game.copy();
        if (!copy.shoot(me(), rx, rz, rp, 0.0)) return null;
        copy.fastForward();
        String post = copy.snapshot().encode();
        JsonObject m = new JsonObject();
        m.addProperty("k", "s");
        m.addProperty("pre", pre);
        m.addProperty("dx", s5(rx));
        m.addProperty("dz", s5(rz));
        m.addProperty("p", s5(rp));
        m.addProperty("sp", 0);
        finish(m, copy, post);
        if (!game.shoot(me(), rx, rz, rp, 0.0)) return null;
        strike(rx, rz);
        expect(post, seq + 1);
        sentSeq = seq + 1;
        return m.toString();
    }

    /** My cue ball placement (ball in hand), like shoot(). */
    public String place(double x, double z) {
        settle();
        double rx = r5(x), rz = r5(z);
        if (!game.canPlaceCueBall(me()) || !game.isValidCuePlace(rx, rz) || sentSeq != 0) return null;
        int pre = game.hash();
        BilliardGame copy = game.copy();
        if (!copy.placeCueBall(me(), rx, rz)) return null;
        String post = copy.snapshot().encode();
        JsonObject m = new JsonObject();
        m.addProperty("k", "p");
        m.addProperty("pre", pre);
        m.addProperty("x", s5(rx));
        m.addProperty("z", s5(rz));
        finish(m, copy, post);
        if (!game.placeCueBall(me(), rx, rz)) return null;
        expect(post, seq + 1);
        canonical();
        sentSeq = seq + 1;
        return m.toString();
    }

    private void finish(JsonObject m, BilliardGame copy, String post) {
        m.addProperty("post", post);
        m.addProperty("h", Snap.hash(post));
        boolean over = copy.getState() == BilliardGame.State.GAME_OVER;
        m.addProperty("next", over ? -1 : copy.getCurrentPlayer() == null ? 0 : sideOf(copy.getCurrentPlayer()));
        if (over) m.addProperty("w", copy.getWinner());
    }

    private void expect(String post, int moveSeq) {
        pendingPost = post;
        pendingHash = Snap.hash(post);
        pendingSeq = moveSeq;
        lastPost = post;
    }

    private void strike(double dx, double dz) {
        BilliardGame.Ball cue = game.getCueBall();
        double len = Math.sqrt(dx * dx + dz * dz);
        lastStrike = cue == null || len < 1e-6 ? null : new double[]{cue.x, cue.z, dx / len, dz / len};
    }

    /** The worker took my move. */
    public void sent(boolean ok) {
        if (ok && sentSeq == seq + 1) seq = sentSeq;
        sentSeq = 0;
    }

    /**
     * A move from the worker (in seq order). false when it does not follow on (a gap: take the stored table).
     * Moves already applied (mine included) are skipped and count as true.
     */
    public boolean apply(int moveSeq, int side, String body) {
        if (moveSeq <= seq) return true;
        if (moveSeq != seq + 1) return false;
        if (sentSeq == moveSeq && side == mySide) {   // my own move came back before the answer did
            seq = moveSeq;
            sentSeq = 0;
            return true;
        }
        JsonObject m;
        String post;
        int pre;
        try {   // anything my table cannot read = false (the caller takes the stored table instead)
            m = new JsonParser().parse(body).getAsJsonObject();
            post = m.has("post") ? m.get("post").getAsString() : null;
            pre = m.has("pre") ? m.get("pre").getAsInt() : 0;
        } catch (RuntimeException e) {
            return false;
        }
        if (Snap.decode(post) == null) return false;
        settle();
        if (game.hash() != pre && lastPost != null && Snap.hash(lastPost) == pre) {
            game.restore(Snap.decode(lastPost));   // start from the table the shooter had
        }
        String who = names[side == 1 ? 1 : 0];
        boolean done;
        lastStrike = null;
        try {
            if ("p".equals(m.get("k").getAsString())) {
                done = game.placeCueBall(who, Double.parseDouble(m.get("x").getAsString()), Double.parseDouble(m.get("z").getAsString()));
            } else {
                double dx = Double.parseDouble(m.get("dx").getAsString()), dz = Double.parseDouble(m.get("dz").getAsString());
                done = game.shoot(who, dx, dz, Double.parseDouble(m.get("p").getAsString()), 0.0);
                if (done) strike(dx, dz);
            }
        } catch (RuntimeException e) {
            done = false;
        }
        expect(post, moveSeq);
        if (!done) {
            // my table could not even play it: take the result as it is
            pendingHash = 0;
            canonical();
        } else if (game.getState() != BilliardGame.State.MOVING) {
            canonical();
        }
        seq = moveSeq;
        return true;
    }

    /** Takes the worker's stored table (after a gap, coming back from a game, a refused move). */
    public void adopt(String state, int atSeq) {
        Snap s = Snap.decode(state);
        if (s == null) return;
        game.restore(s);
        pendingPost = null;
        lastPost = state;
        seq = atSeq;
        sentSeq = 0;
    }
}
