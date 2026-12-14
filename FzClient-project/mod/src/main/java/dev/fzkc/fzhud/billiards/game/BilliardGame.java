package dev.fzkc.fzhud.billiards.game;

import java.util.ArrayList;
import java.util.List;

/**
 * 8-ball pool on a 6 x 3 block table (ported from FBW Nametag Overlay's billiards, same rules and physics).
 * Pure logic: doubles, + - * / and sqrt only, in a fixed order, so the same inputs give the same table everywhere.
 * Players are names; a player's team is their index mod 2 (0 = red, 1 = blue). Fewer than 2 players = practice.
 * Ported from FBW Nametag Overlay 1.77 by Fuzuki_flan17 (the same author).
 */
public class BilliardGame {
    public static final double LENGTH = 6.0;
    public static final double WIDTH = 3.0;
    public static final double R = 0.1;
    public static final double CORNER_POCKET = 0.21;
    public static final double SIDE_POCKET = 0.18;
    public static final int SUBSTEPS = 10;
    public static final double MIN_SHOT_SPEED = 0.03;
    public static final double MAX_SHOT_SPEED = 0.55;
    private static final double DAMPING = 0.982;
    private static final double ROLL_DECEL = 0.0011;
    private static final double STOP_SPEED = 0.002;
    private static final double BALL_BOUNCE = 0.95;
    private static final double CUSHION_BOUNCE = 0.78;
    private static final int MAX_FAST_FORWARD_TICKS = 2400;
    private static final double SPIN_EFFECT = 0.75;
    public static final double[][] POCKETS = {{0.0, 0.0, 0.21}, {6.0, 0.0, 0.21}, {0.0, 3.0, 0.21}, {6.0, 3.0, 0.21}, {3.0, 0.0, 0.18}, {3.0, 3.0, 0.18}};

    private static final Listener SILENT = new Listener() {
        @Override public void message(String text) {}
        @Override public void title(String playerName, String title, String subtitle) {}
        @Override public void sound(Sound sound, double x, double z, float volume) {}
    };

    private final List<Ball> balls = new ArrayList<Ball>();
    private final List<String> players = new ArrayList<String>();
    private State state = State.READY;
    private String currentPlayer = null;
    private final Group[] teamGroup = {Group.NONE, Group.NONE};
    private final int[] teamRotation = {0, 0};
    private String shooter = null;
    private int firstHit = -1;
    private final List<Integer> pocketedThisShot = new ArrayList<Integer>();
    private boolean cuePocketed = false;
    private boolean shooterWasOnEight = false;
    private int shotCount = 0;
    /** The winning team once the game is over (-1 = not over). */
    private int winner = -1;
    private Listener listener = SILENT;

    public static boolean isSolid(int n) {
        return n >= 1 && n <= 7;
    }

    public static boolean isStripe(int n) {
        return n >= 9 && n <= 15;
    }

    public BilliardGame(List<String> playerNames) {
        reset(playerNames);
    }

    public BilliardGame copy() {
        BilliardGame c = new BilliardGame(players);
        c.balls.clear();
        for (Ball b : balls) {
            Ball nb = new Ball(b.number, b.x, b.z);
            nb.prevX = b.prevX;
            nb.prevZ = b.prevZ;
            nb.vx = b.vx;
            nb.vz = b.vz;
            nb.spin = b.spin;
            c.balls.add(nb);
        }
        c.state = state;
        c.currentPlayer = currentPlayer;
        c.teamGroup[0] = teamGroup[0];
        c.teamGroup[1] = teamGroup[1];
        c.teamRotation[0] = teamRotation[0];
        c.teamRotation[1] = teamRotation[1];
        c.shotCount = shotCount;
        c.winner = winner;
        return c;
    }

    public void setListener(Listener listener) {
        this.listener = listener == null ? SILENT : listener;
    }

    public List<Ball> getBalls() { return balls; }

    public State getState() { return state; }

    public List<String> getPlayers() { return players; }

    public String getCurrentPlayer() { return currentPlayer; }

    public boolean isPractice() { return players.size() < 2; }

    public int getShotCount() { return shotCount; }

    public int getWinner() { return winner; }

    public boolean isOnTable(int number) {
        for (Ball b : balls) if (b.number == number) return true;
        return false;
    }

    public boolean canPlaceCueBall(String name) {
        return state == State.BALL_IN_HAND && (isPractice() || name.equals(currentPlayer));
    }

    public Ball getCueBall() {
        for (Ball b : balls) if (b.number == 0) return b;
        return null;
    }

    public int teamOf(String name) {
        int index = players.indexOf(name);
        return index < 0 ? 0 : index % 2;
    }

    public Group groupOfTeam(int team) {
        return teamGroup[team];
    }

    public int remaining(Group group) {
        int count = 0;
        for (Ball b : balls) if (group.contains(b.number)) count++;
        return count;
    }

    public void reset(List<String> playerNames) {
        balls.clear();
        players.clear();
        for (String name : playerNames) {
            if (name.isEmpty() || players.contains(name)) continue;
            players.add(name);
        }
        balls.add(new Ball(0, 1.5, 1.5));
        int[][] rows = {{1}, {9, 2}, {10, 8, 3}, {11, 4, 12, 5}, {6, 13, 7, 14, 15}};
        double gap = 0.202;
        double rowStep = gap * Math.sqrt(3.0) / 2.0;
        for (int row = 0; row < rows.length; ++row) {
            for (int i = 0; i < rows[row].length; ++i) {
                double x = 4.5 + row * rowStep;
                double z = 1.5 + (i - row / 2.0) * gap;
                balls.add(new Ball(rows[row][i], x, z));
            }
        }
        state = State.READY;
        shotCount = 0;
        winner = -1;
        teamGroup[0] = Group.NONE;
        teamGroup[1] = Group.NONE;
        teamRotation[0] = 0;
        teamRotation[1] = 0;
        currentPlayer = players.isEmpty() ? null : players.get(0);
    }

    /** Who breaks (online matches let the guest, player 2, start). */
    public void setCurrentPlayer(String name) {
        if (players.contains(name)) currentPlayer = name;
    }

    private List<String> membersOf(int team) {
        List<String> list = new ArrayList<String>();
        for (int i = team; i < players.size(); i += 2) list.add(players.get(i));
        return list;
    }

    public String whyCannotShoot(String name) {
        if (state == State.GAME_OVER) return BilliardText.t("ゲーム終了！ メニューの「もう一度」で並べ直せます");
        if (state == State.MOVING) return BilliardText.t("球が止まるまで待ってね");
        if (state == State.BALL_IN_HAND) {
            return canPlaceCueBall(name) ? BilliardText.t("まず白球を置いてね（台の上を右クリック）")
                    : BilliardText.f("{0} が白球を置くのを待ってね", currentPlayer);
        }
        if (!isPractice() && !name.equals(currentPlayer)) return BilliardText.f("今は {0} の番です", currentPlayer);
        if (getCueBall() == null) return BilliardText.t("白球がありません");
        return null;
    }

    public boolean shoot(String name, double dirX, double dirZ, double power, double spin) {
        if (state == State.MOVING) fastForward();
        if (whyCannotShoot(name) != null) return false;
        double len = Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (len < 1.0E-6) return false;
        power = Math.max(0.0, Math.min(1.0, power));
        Ball cue = getCueBall();
        double speed = 0.03 + 0.52 * power;   // literals as in the original (bit-identical physics)
        cue.vx = dirX / len * speed;
        cue.vz = dirZ / len * speed;
        cue.spin = Math.max(-1.0, Math.min(1.0, spin));
        ++shotCount;
        shooter = name;
        firstHit = -1;
        pocketedThisShot.clear();
        cuePocketed = false;
        Group myGroup = isPractice() ? Group.NONE : teamGroup[teamOf(name)];
        shooterWasOnEight = myGroup != Group.NONE && remaining(myGroup) == 0;
        state = State.MOVING;
        listener.sound(Sound.CUE_HIT, cue.x, cue.z, (float) (0.5 + power * 0.5));
        return true;
    }

    public boolean isValidCuePlace(double x, double z) {
        if (x < 0.1 || x > 5.9 || z < 0.1 || z > 2.9) return false;
        for (double[] p : POCKETS) {
            double dx = x - p[0];
            double dz = z - p[1];
            if (dx * dx + dz * dz < (p[2] + R) * (p[2] + R)) return false;
        }
        for (Ball b : balls) {
            if (b.number == 0) continue;
            double dx = b.x - x;
            double dz = b.z - z;
            if (dx * dx + dz * dz < (2 * R) * (2 * R)) return false;
        }
        return true;
    }

    public boolean placeCueBall(String name, double x, double z) {
        if (state == State.MOVING) fastForward();
        if (!canPlaceCueBall(name) || !isValidCuePlace(x, z)) return false;
        for (int i = balls.size() - 1; i >= 0; i--) if (balls.get(i).number == 0) balls.remove(i);
        balls.add(0, new Ball(0, x, z));
        state = State.READY;
        listener.message("§7" + BilliardText.f("{0} が白球を置きました", name));
        return true;
    }

    public void fastForward() {
        final Listener saved = listener;
        listener = new Listener() {
            @Override public void message(String text) { saved.message(text); }
            @Override public void title(String p, String t, String s) { saved.title(p, t, s); }
            @Override public void sound(Sound s, double x, double z, float v) {}
            @Override public void gameOver(List<String> winners) { saved.gameOver(winners); }
        };
        try {
            for (int i = 0; i < MAX_FAST_FORWARD_TICKS && state == State.MOVING; ++i) tick();
        } finally {
            listener = saved;
        }
    }

    public void tick() {
        for (Ball b : balls) {
            b.prevX = b.x;
            b.prevZ = b.z;
        }
        if (state != State.MOVING) return;
        for (int i = 0; i < SUBSTEPS; ++i) step(0.1);
        applyFriction();
        for (Ball b : balls) if (b.isMoving()) return;
        finishShot();
    }

    private void step(double dt) {
        for (Ball b : balls) {
            b.x += b.vx * dt;
            b.z += b.vz * dt;
        }
        for (int i = 0; i < balls.size(); ++i) {
            for (int j = i + 1; j < balls.size(); ++j) collide(balls.get(i), balls.get(j));
        }
        List<Ball> fallen = new ArrayList<Ball>();
        for (Ball b : balls) {
            if (isInPocket(b)) fallen.add(b);
            else bounceOnCushion(b);
        }
        for (Ball b : fallen) pocket(b);
    }

    private void collide(Ball a, Ball b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double distSq = dx * dx + dz * dz;
        double minDist = 2 * R;
        if (distSq >= minDist * minDist || distSq < 1.0E-12) return;
        double dist = Math.sqrt(distSq);
        double nx = dx / dist;
        double nz = dz / dist;
        double overlap = (minDist - dist) / 2.0;
        a.x -= nx * overlap;
        a.z -= nz * overlap;
        b.x += nx * overlap;
        b.z += nz * overlap;
        double approach = (a.vx - b.vx) * nx + (a.vz - b.vz) * nz;
        if (approach <= 0.0) return;
        double impulse = approach * 1.95 / 2.0;   // (1 + BALL_BOUNCE) / 2, written as the original did
        a.vx -= impulse * nx;
        a.vz -= impulse * nz;
        b.vx += impulse * nx;
        b.vz += impulse * nz;
        if (a.number == 0 && a.spin != 0.0) {
            a.vx += nx * approach * a.spin * SPIN_EFFECT;
            a.vz += nz * approach * a.spin * SPIN_EFFECT;
            a.spin = 0.0;
        } else if (b.number == 0 && b.spin != 0.0) {
            b.vx -= nx * approach * b.spin * SPIN_EFFECT;
            b.vz -= nz * approach * b.spin * SPIN_EFFECT;
            b.spin = 0.0;
        }
        if (firstHit < 0) {
            if (a.number == 0) firstHit = b.number;
            else if (b.number == 0) firstHit = a.number;
        }
        if (impulse > 0.005) listener.sound(Sound.BALL_HIT, a.x, a.z, (float) Math.min(1.0, impulse * 6.0));
    }

    private static boolean isInPocket(Ball b) {
        for (double[] p : POCKETS) {
            double dx = b.x - p[0];
            double dz = b.z - p[1];
            if (dx * dx + dz * dz < p[2] * p[2]) return true;
        }
        return b.x < -0.1 || b.x > 6.1 || b.z < -0.1 || b.z > 3.1;
    }

    private static boolean isNearPocketMouth(Ball b) {
        for (double[] p : POCKETS) {
            double dx = b.x - p[0];
            double dz = b.z - p[1];
            double mouth = p[2] + 0.12;
            if (dx * dx + dz * dz < mouth * mouth) return true;
        }
        return false;
    }

    private void bounceOnCushion(Ball b) {
        if (isNearPocketMouth(b)) return;
        boolean hit = false;
        if (b.x < 0.1 && b.vx < 0.0) {
            b.x = 0.1;
            b.vx = -b.vx * CUSHION_BOUNCE;
            hit = true;
        } else if (b.x > 5.9 && b.vx > 0.0) {
            b.x = 5.9;
            b.vx = -b.vx * CUSHION_BOUNCE;
            hit = true;
        }
        if (b.z < 0.1 && b.vz < 0.0) {
            b.z = 0.1;
            b.vz = -b.vz * CUSHION_BOUNCE;
            hit = true;
        } else if (b.z > 2.9 && b.vz > 0.0) {
            b.z = 2.9;
            b.vz = -b.vz * CUSHION_BOUNCE;
            hit = true;
        }
        if (hit) {
            double speed = Math.sqrt(b.vx * b.vx + b.vz * b.vz);
            if (speed > 0.015) listener.sound(Sound.CUSHION, b.x, b.z, (float) Math.min(1.0, speed * 4.0));
        }
    }

    private void pocket(Ball b) {
        balls.remove(b);
        listener.sound(Sound.POCKET, b.x, b.z, 0.8f);
        if (b.number == 0) {
            cuePocketed = true;
            listener.message("§c" + BilliardText.t("白球がポケットに落ちた！（ファウル）"));
        } else {
            pocketedThisShot.add(b.number);
            listener.message("§a" + BilliardText.f("{0} 番がポケットイン！", b.number));
        }
    }

    private void applyFriction() {
        for (Ball b : balls) {
            double speed = Math.sqrt(b.vx * b.vx + b.vz * b.vz);
            if (speed == 0.0) continue;
            double newSpeed = speed * DAMPING - ROLL_DECEL;
            if (newSpeed < STOP_SPEED) {
                b.vx = 0.0;
                b.vz = 0.0;
                b.spin = 0.0;
                continue;
            }
            b.vx = b.vx / speed * newSpeed;
            b.vz = b.vz / speed * newSpeed;
        }
    }

    private void finishShot() {
        state = State.READY;
        if (isPractice()) {
            if (cuePocketed) {
                state = State.BALL_IN_HAND;
                listener.message("§e" + BilliardText.t("台の上を右クリックして白球を置いてね"));
            }
            if (remainingObjectBalls() == 0) {
                listener.message("§6" + BilliardText.f("全部入れた！ {0} 打でクリア！", shotCount));
            }
            return;
        }
        int team = teamOf(shooter);
        Group myGroup = teamGroup[team];
        String foul = null;
        if (cuePocketed) {
            foul = "白球を落とした";
        } else if (firstHit < 0) {
            foul = "どの球にも当たらなかった";
        } else if (myGroup != Group.NONE) {
            if (shooterWasOnEight && firstHit != 8) foul = "8 番より先に別の球に当てた";
            else if (!shooterWasOnEight && !myGroup.contains(firstHit)) foul = "相手の球（か 8 番）に先に当てた";
        }
        if (pocketedThisShot.contains(8)) {
            if (shooterWasOnEight && foul == null) win(team, BilliardText.f("{0} が 8 番を沈めた！", shooter));
            else win(1 - team, BilliardText.f("{0} が 8 番を早く落としてしまった", shooter));
            return;
        }
        if (myGroup == Group.NONE && foul == null) {
            for (int n : pocketedThisShot) {
                if (!isSolid(n) && !isStripe(n)) continue;
                myGroup = isSolid(n) ? Group.SOLID : Group.STRIPE;
                teamGroup[team] = myGroup;
                teamGroup[1 - team] = myGroup.opposite();
                listener.message(BilliardText.f("{0}§r は {1}§r に決定！", BilliardText.team(team), BilliardText.group(myGroup)));
                break;
            }
        }
        boolean pottedOwn = false;
        for (int n : pocketedThisShot) if (myGroup.contains(n)) pottedOwn = true;
        if (foul != null) {
            listener.message("§c" + BilliardText.f("ファウル：{0}", BilliardText.t(foul)));
            nextTurn();
            state = State.BALL_IN_HAND;
            listener.message("§e" + BilliardText.f("{0} はボールインハンド！台の上を右クリックして白球を置いてね", currentPlayer));
        } else if (pottedOwn) {
            listener.message("§a" + BilliardText.f("{0} はもう一回打てます", shooter));
        } else {
            nextTurn();
        }
        announceTurn();
    }

    private void nextTurn() {
        int myTeam = teamOf(shooter);
        int nextTeam = 1 - myTeam;
        List<String> members = membersOf(nextTeam);
        if (members.isEmpty()) {
            nextTeam = myTeam;
            members = membersOf(myTeam);
        }
        if (members.isEmpty()) return;
        currentPlayer = members.get(teamRotation[nextTeam] % members.size());
        teamRotation[nextTeam] = teamRotation[nextTeam] + 1;
    }

    private void win(int team, String reason) {
        state = State.GAME_OVER;
        winner = team;
        String winners = String.join("・", membersOf(team));
        String line = BilliardText.TEAM_COLORS[team] + "§l" + BilliardText.f("{0} の勝ち！", winners);
        listener.message("§e" + reason);
        listener.message(line);
        listener.title(null, line, reason);
        listener.gameOver(membersOf(team));
    }

    private void announceTurn() {
        if (isPractice() || currentPlayer == null || state == State.GAME_OVER) return;
        listener.message("§e" + BilliardText.f("▶ {0} の番", currentPlayer));
        listener.title(currentPlayer, "§e" + BilliardText.t("あなたの番！"), BilliardText.t(state == State.BALL_IN_HAND
                ? "台の上を右クリックして白球を置こう" : "右クリック長押しで構えて、離して打つ"));
    }

    private int remainingObjectBalls() {
        int count = 0;
        for (Ball b : balls) if (b.number != 0) count++;
        return count;
    }

    // ------------------------------------------------------------------ state transfer (online matches)

    /** The table at rest as a value (balls rounded to 5 decimals, the form that is sent). */
    public Snap snapshot() {
        Snap s = new Snap();
        s.state = state == State.MOVING ? State.READY.ordinal() : state.ordinal();
        s.current = currentPlayer == null ? -1 : players.indexOf(currentPlayer);
        s.g0 = teamGroup[0].ordinal();
        s.g1 = teamGroup[1].ordinal();
        s.shotCount = shotCount;
        s.winner = winner;
        s.balls = new double[balls.size()][];
        for (int i = 0; i < balls.size(); i++) {
            Ball b = balls.get(i);
            s.balls[i] = new double[]{b.number, Snap.round(b.x), Snap.round(b.z)};
        }
        return s;
    }

    /** Puts the table into this state (all balls at rest, in the snapshot's order: the order matters for the physics). */
    public void restore(Snap s) {
        balls.clear();
        for (double[] b : s.balls) balls.add(new Ball((int) b[0], b[1], b[2]));
        int st = Math.max(0, Math.min(State.values().length - 1, s.state));
        state = State.values()[st] == State.MOVING ? State.READY : State.values()[st];
        currentPlayer = s.current >= 0 && s.current < players.size() ? players.get(s.current) : (players.isEmpty() ? null : currentPlayer);
        teamGroup[0] = Group.values()[Math.max(0, Math.min(2, s.g0))];
        teamGroup[1] = Group.values()[Math.max(0, Math.min(2, s.g1))];
        shotCount = s.shotCount;
        winner = (s.winner == 0 || s.winner == 1) && players.size() >= 2 ? s.winner : -1;
        cuePocketed = false;
        pocketedThisShot.clear();
    }

    public int hash() {
        return snapshot().hash();
    }

    // ------------------------------------------------------------------ types

    public interface Listener {
        void message(String text);

        void title(String playerName, String title, String subtitle);

        void sound(Sound sound, double x, double z, float volume);

        default void gameOver(List<String> winners) {}
    }

    public enum Sound { CUE_HIT, BALL_HIT, CUSHION, POCKET }

    public enum Group {
        NONE("未定", "§7"),
        SOLID("ソリッド(1-7)", "§6"),
        STRIPE("ストライプ(9-15)", "§b");

        public final String label;
        public final String color;

        Group(String label, String color) {
            this.label = label;
            this.color = color;
        }

        public boolean contains(int n) {
            return this == SOLID && isSolid(n) || this == STRIPE && isStripe(n);
        }

        Group opposite() {
            return this == SOLID ? STRIPE : (this == STRIPE ? SOLID : NONE);
        }
    }

    public enum State { READY, MOVING, BALL_IN_HAND, GAME_OVER }

    public static class Ball {
        public final int number;
        public double x, z, prevX, prevZ, vx, vz, spin;

        Ball(int number, double x, double z) {
            this.number = number;
            this.x = this.prevX = x;
            this.z = this.prevZ = z;
        }

        public boolean isMoving() {
            return vx != 0.0 || vz != 0.0;
        }
    }
}
