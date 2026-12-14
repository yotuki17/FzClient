package dev.fzkc.fzhud.billiards.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The CPU player: tries every sensible aim at a few powers on a copy of the table and keeps the best.
 * Ported from FBW Nametag Overlay 1.77 by Fuzuki_flan17 (the same author).
 */
public class BilliardAI {
    public static final String CPU_NAME = "[CPU]";
    private static final double[] POWERS = {0.22, 0.4, 0.6, 0.85};
    private final Random random;
    private final double aimError;

    public BilliardAI(long seed, double aimErrorDegrees) {
        this.random = new Random(seed);
        this.aimError = Math.toRadians(aimErrorDegrees);
    }

    /** Aim noise for the "CPUの強さ" choice (0 = easy, 1 = normal, 2 = hard). */
    public static double noiseFor(int level) {
        return level == 0 ? 6.0 : level == 2 ? 0.4 : 1.5;
    }

    public Shot chooseShot(BilliardGame game) {
        String me = game.getCurrentPlayer();
        BilliardGame.Ball cue = game.getCueBall();
        if (cue == null) return new Shot(1.0, 0.0, 0.5);
        Shot best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (double[] aim : candidateAims(game, me, cue.x, cue.z)) {
            for (double power : POWERS) {
                Shot shot = new Shot(aim[0], aim[1], power);
                double score = evaluate(game, me, shot);
                if (score > bestScore) {
                    bestScore = score;
                    best = shot;
                }
            }
        }
        if (best == null) return new Shot(1.0, 0.0, 0.5);
        double angle = Math.atan2(best.dirZ, best.dirX) + random.nextGaussian() * aimError;
        return new Shot(Math.cos(angle), Math.sin(angle), best.power);
    }

    private List<double[]> candidateAims(BilliardGame game, String me, double cx, double cz) {
        List<double[]> aims = new ArrayList<double[]>();
        for (BilliardGame.Ball target : game.getBalls()) {
            if (!isLegalTarget(game, me, target.number)) continue;
            addAim(aims, target.x - cx, target.z - cz);
            for (double[] p : BilliardGame.POCKETS) {
                double px = p[0] - target.x;
                double pz = p[1] - target.z;
                double len = Math.sqrt(px * px + pz * pz);
                if (len < 1.0E-6) continue;
                double ghostX = target.x - px / len * 2.0 * BilliardGame.R;
                double ghostZ = target.z - pz / len * 2.0 * BilliardGame.R;
                double ax = ghostX - cx;
                double az = ghostZ - cz;
                if (ax * px + az * pz <= 0.0) continue;
                addAim(aims, ax, az);
            }
        }
        return aims;
    }

    private static void addAim(List<double[]> aims, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len > 1.0E-6) aims.add(new double[]{dx / len, dz / len});
    }

    private static boolean isLegalTarget(BilliardGame game, String me, int number) {
        if (number == 0) return false;
        if (game.isPractice()) return true;
        BilliardGame.Group group = game.groupOfTeam(game.teamOf(me));
        if (group == BilliardGame.Group.NONE) return number != 8;
        if (game.remaining(group) == 0) return number == 8;
        return group.contains(number);
    }

    public Place choosePlace(BilliardGame game) {
        String me = game.getCurrentPlayer();
        Place best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (BilliardGame.Ball target : game.getBalls()) {
            if (!isLegalTarget(game, me, target.number)) continue;
            for (double[] p : BilliardGame.POCKETS) {
                double px = p[0] - target.x;
                double pz = p[1] - target.z;
                double len = Math.sqrt(px * px + pz * pz);
                if (len < 1.0E-6) continue;
                px /= len;
                pz /= len;
                for (double back : new double[]{0.5, 0.9}) {
                    double x = target.x - px * (0.2 + back);
                    double z = target.z - pz * (0.2 + back);
                    if (!game.isValidCuePlace(x, z)) continue;
                    BilliardGame trial = game.copy();
                    if (!trial.placeCueBall(me, x, z)) continue;
                    double score = evaluate(trial, me, new Shot(px, pz, 0.4));
                    if (score > bestScore) {
                        bestScore = score;
                        best = new Place(x, z);
                    }
                }
            }
        }
        if (best != null) return best;
        for (double x = 1.5; x > 0.1; x -= 0.25) {
            for (double z = 1.5; z < 2.9; z += 0.25) {
                if (game.isValidCuePlace(x, z)) return new Place(x, z);
            }
        }
        return new Place(1.5, 1.5);
    }

    private static double evaluate(BilliardGame game, String me, Shot shot) {
        BilliardGame trial = game.copy();
        int myTeam = trial.teamOf(me);
        final List<String> winners = new ArrayList<String>();
        trial.setListener(new BilliardGame.Listener() {
            @Override public void message(String text) {}
            @Override public void title(String p, String t, String s) {}
            @Override public void sound(BilliardGame.Sound s, double x, double z, float v) {}
            @Override public void gameOver(List<String> w) { winners.addAll(w); }
        });
        List<Integer> before = new ArrayList<Integer>();
        for (BilliardGame.Ball b : trial.getBalls()) before.add(b.number);
        if (!trial.shoot(me, shot.dirX, shot.dirZ, shot.power, 0.0)) return Double.NEGATIVE_INFINITY;
        trial.fastForward();
        if (trial.getState() == BilliardGame.State.GAME_OVER) return winners.contains(me) ? 10000.0 : -10000.0;
        BilliardGame.Group mine = trial.isPractice() ? BilliardGame.Group.NONE : trial.groupOfTeam(myTeam);
        int myPotted = 0;
        int otherPotted = 0;
        for (int n : before) {
            if (n == 0 || n == 8 || trial.isOnTable(n)) continue;
            if (mine == BilliardGame.Group.NONE || mine.contains(n)) myPotted++;
            else otherPotted++;
        }
        double score = myPotted * 100 - otherPotted * 30;
        if (me.equals(trial.getCurrentPlayer()) && trial.getState() == BilliardGame.State.READY) score += 60.0;
        if (trial.getState() == BilliardGame.State.BALL_IN_HAND && !trial.canPlaceCueBall(me)) score -= 150.0;
        BilliardGame.Ball cue = trial.getCueBall();
        if (cue != null) {
            double edge = Math.min(Math.min(cue.x, 6.0 - cue.x), Math.min(cue.z, 3.0 - cue.z));
            score += Math.min(edge, 0.5) * 10.0;
        }
        return score - Math.abs(shot.power - 0.45) * 5.0;
    }

    public static final class Place {
        public final double x, z;

        public Place(double x, double z) {
            this.x = x;
            this.z = z;
        }
    }

    public static final class Shot {
        public final double dirX, dirZ, power;

        public Shot(double dirX, double dirZ, double power) {
            this.dirX = dirX;
            this.dirZ = dirZ;
            this.power = power;
        }
    }
}
