package dev.fzkc.fzhud.billiards.game;

import java.util.Arrays;
import java.util.List;

/**
 * The billiards logic checked on its own (DevTest mode "bilsim", or java ... BilliardSim [games]): seeded CPU vs
 * CPU games must end, every shot must come to rest, a table sent as text must come back as the same table, and the
 * same shot from the same table must give the same result twice (what keeps two players' tables the same).
 */
public final class BilliardSim {
    private BilliardSim() {}

    public static final class Result {
        public int games, shots, failures, longest, maxRestTicks;
        public final StringBuilder log = new StringBuilder();

        void fail(String s) {
            failures++;
            if (log.length() < 4000) log.append("FAIL ").append(s).append('\n');
        }

        @Override
        public String toString() {
            return "games=" + games + " shots=" + shots + " longest=" + longest + " maxRest=" + maxRestTicks + " failures=" + failures;
        }
    }

    public static Result run(int games, long seed) {
        Result res = new Result();
        List<String> names = Arrays.asList("Host", "Guest");
        for (int g = 0; g < games; g++) {
            try {
                game(res, names, seed + g * 7919L, g);
            } catch (Throwable e) {
                res.fail("game " + g + " threw " + e);
            }
            res.games++;
        }
        return res;
    }

    private static void game(Result res, List<String> names, long seed, int g) {
        BilliardGame game = new BilliardGame(names);
        game.setCurrentPlayer("Guest");
        game.restore(Snap.decode(game.snapshot().encode()));   // an online match starts from the rack as sent (OnlineMatch)
        BilliardAI[] ai = {new BilliardAI(seed, BilliardAI.noiseFor(g % 3)), new BilliardAI(seed + 1, BilliardAI.noiseFor((g + 1) % 3))};
        int shots = 0;
        while (game.getState() != BilliardGame.State.GAME_OVER) {
            if (shots >= 400) {
                res.fail("game " + g + " did not end in 400 shots");
                return;
            }
            int side = names.indexOf(game.getCurrentPlayer());
            String who = game.getCurrentPlayer();
            Snap pre = game.snapshot();
            String preText = pre.encode();
            // a table sent as text is the same table
            Snap back = Snap.decode(preText);
            if (back == null || back.hash() != pre.hash() || !back.encode().equals(preText)) res.fail("game " + g + " snap round trip at shot " + shots);
            // the receiver's table is made from the text: it must give the same hash
            BilliardGame fresh = new BilliardGame(names);
            fresh.restore(back);
            if (fresh.hash() != pre.hash()) res.fail("game " + g + " restore hash at shot " + shots);
            if (game.getState() == BilliardGame.State.BALL_IN_HAND) {
                BilliardAI.Place p = ai[side].choosePlace(game);
                double x = Snap.round(p.x), z = Snap.round(p.z);
                if (!game.placeCueBall(who, x, z)) {
                    res.fail("game " + g + " placement refused at " + x + "," + z);
                    return;
                }
                fresh.placeCueBall(who, x, z);
                if (fresh.hash() != game.hash()) res.fail("game " + g + " placement differs");
                continue;
            }
            BilliardAI.Shot s = ai[side].chooseShot(game);
            double dx = Snap.round(s.dirX), dz = Snap.round(s.dirZ), p = Snap.round(s.power);
            // the same shot from the same (sent) table, twice: the same result
            Twin twin = new Twin(names, back, who, dx, dz, p);
            if (!game.shoot(who, dx, dz, p, 0.0)) {
                res.fail("game " + g + " shot refused: " + game.whyCannotShoot(who));
                return;
            }
            int ticks = 0;
            while (game.getState() == BilliardGame.State.MOVING && ticks < 3000) {
                game.tick();
                ticks++;
            }
            res.maxRestTicks = Math.max(res.maxRestTicks, ticks);
            if (ticks > 300) res.fail("game " + g + " shot " + shots + " took " + ticks + " ticks to rest");
            shots++;
            res.shots++;
            int a = twin.result(), b = new Twin(names, back, who, dx, dz, p).result();
            if (a != b) res.fail("game " + g + " shot " + shots + " not deterministic");
            // the receiver plays it from the restored table: the same as the shooter's game (which ticked naturally)
            if (a != game.hash()) res.fail("game " + g + " shot " + shots + " receiver differs");
            // and the shooter's result as text gives the same table again
            Snap post = Snap.decode(game.snapshot().encode());
            Twin.check(res, names, post, g, shots);
            // both sides go on from the sent result (as an online match does)
            game.restore(post);
        }
        res.longest = Math.max(res.longest, shots);
    }

    /** One shot played on its own copy of a sent table (fast-forwarded, as a late receiver does). */
    private static final class Twin {
        private final BilliardGame g;

        Twin(List<String> names, Snap from, String who, double dx, double dz, double p) {
            g = new BilliardGame(names);
            g.restore(from);
            g.shoot(who, dx, dz, p, 0.0);
            g.fastForward();
        }

        int result() {
            return g.hash();
        }

        static void check(Result res, List<String> names, Snap post, int game, int shot) {
            BilliardGame f = new BilliardGame(names);
            f.restore(post);
            if (f.hash() != post.hash()) res.fail("game " + game + " shot " + shot + " restore(post) hash");
        }
    }

    public static void main(String[] args) {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 200;
        long t = System.currentTimeMillis();
        Result r = run(n, 20261214L);
        System.out.print(r.log);
        System.out.println("bilsim " + (r.failures == 0 ? "ok " : "FAILED ") + r + " in " + (System.currentTimeMillis() - t) + " ms");
    }
}
