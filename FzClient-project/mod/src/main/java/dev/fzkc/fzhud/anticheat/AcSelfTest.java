package dev.fzkc.fzhud.anticheat;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.EnumSet;
import java.util.Random;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=acsynth): made-up players moving tick by tick, legit ones (must never be flagged,
 * with both strictness levels and 3 random seeds each) and cheating ones (must be flagged for exactly their cheat).
 * Logs "PASS ac ..." / "FAIL ac ..." lines and "ac synth done pass=N fail=M".
 */
public final class AcSelfTest {
    private AcSelfTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;
    /** The next Sims run with the checks of a replay at an unknown speed. */
    private static boolean replaySubset;

    /** A made-up player: moves, reports its position only on "update" ticks, and feeds the checks. */
    static final class Sim {
        final Track t;
        final Params p = new Params();
        final Random r;
        final EnumSet<Check> got = EnumSet.noneOf(Check.class);
        final Sample s = new Sample();
        int tick = 1000;
        double x, y = 100, z, rx, ry, rz;
        float yaw;
        boolean sprint, sneak, using, support = true, supportNear = true, slippery, liquid, climb, web, ground = true, ceiling;
        byte held, count = 16;
        float mul = 1f;
        int updEvery = 1;
        boolean silent;
        float yawJitter = 8f;

        Sim(long seed, int level, boolean ka) {
            r = new Random(seed);
            t = new Track(new UUID(seed, 7), "Sim", 1, tick);
            p.level = level;
            p.on[Check.KILLAURA.ordinal()] = ka;
            if (replaySubset) {
                // a replay at an unknown playback speed (AntiCheat.fillParams)
                p.rateSafe = false;
                for (Check c : new Check[]{Check.VELOCITY, Check.NOSLOW, Check.SCAFFOLD, Check.SPEED, Check.FLY, Check.KILLAURA}) p.on[c.ordinal()] = false;
            }
            p.listener = (tr, c) -> got.add(c);
            rx = x;
            ry = y;
            rz = z;
        }

        double jit(double v) {
            return v + (r.nextDouble() * 2 - 1) * 0.01;
        }

        /** One tick: moves by (dx, dy, dz) and feeds a sample. */
        void step(double dx, double dy, double dz) {
            x += dx;
            y += dy;
            z += dz;
            boolean upd = !silent && (updEvery <= 1 || tick % updEvery == 0);
            if (upd) {
                rx = Math.round(x * 32) / 32.0;
                ry = Math.round(y * 32) / 32.0;
                rz = Math.round(z * 32) / 32.0;
            }
            s.clear();
            s.tick = tick;
            s.x = rx;
            s.y = ry;
            s.z = rz;
            s.yaw = yaw + (float) ((r.nextDouble() * 2 - 1) * yawJitter);
            s.updated = upd;
            s.pktGround = ground;
            s.sprint = sprint;
            s.sneak = sneak;
            s.using = using;
            s.held = held;
            s.heldCount = held == 0 ? 0 : count;
            s.support = support;
            s.supportNear = supportNear || support;
            s.slippery = slippery;
            s.liquid = liquid;
            s.climb = climb;
            s.web = web;
            s.ceiling = ceiling;
            s.speedMul = mul;
            Checks.tick(t, s, p);
            tick++;
        }

        /** Moves at a speed (with jitter) towards a direction (Minecraft yaw), head looking at yaw + headOff. */
        void walk(double speed, float moveYaw, float headOff) {
            double v = jit(speed);
            yaw = moveYaw + headOff;
            step(-Math.sin(Math.toRadians(moveYaw)) * v, 0, Math.cos(Math.toRadians(moveYaw)) * v);
        }

        void idle(int n) {
            for (int i = 0; i < n; i++) step(0, 0, 0);
        }
    }

    private static void expect(String name, Sim sim, EnumSet<Check> want, EnumSet<Check> allowed) {
        EnumSet<Check> extra = EnumSet.copyOf(sim.got);
        extra.removeAll(want);
        extra.removeAll(allowed);
        boolean ok = extra.isEmpty() && sim.got.containsAll(want);
        if (ok) pass++;
        else fail++;
        LOG.info((ok ? "PASS " : "FAIL ") + "ac " + name + " got=" + sim.got + " want=" + want
                + " vl=" + vls(sim.t));
    }

    private static String vls(Track t) {
        StringBuilder sb = new StringBuilder();
        for (Check c : Check.ALL) if (t.vl(c) > 0.01f) sb.append(c.code).append('=').append(Math.round(t.vl(c) * 100) / 100.0).append(' ');
        return sb.toString().trim();
    }

    private static final EnumSet<Check> NONE = EnumSet.noneOf(Check.class);

    public static void run() {
        pass = 0;
        fail = 0;
        for (int level = 0; level <= 1; level++) {
            for (long seed = 1; seed <= 3; seed++) {
                String sfx = " lv" + level + " s" + seed;
                expect("L1 sprint" + sfx, l1(seed, level), NONE, NONE);
                expect("L2 bhop" + sfx, bhop(seed, level, 0.35, 1f), NONE, NONE);
                expect("L3 speed2" + sfx, bhop(seed, level, 0.50, 1.4f), NONE, NONE);
                expect("L3b speed2 colour" + sfx, bhop(seed, level, 0.50, 1.45f), NONE, NONE);
                expect("L4 ice" + sfx, l4(seed, level), NONE, NONE);
                expect("L5 knockback" + sfx, l5(seed, level), NONE, NONE);
                expect("L6 pearl" + sfx, l6(seed, level), NONE, NONE);
                expect("L7 fireball" + sfx, l7(seed, level), NONE, NONE);
                expect("L8 blockhit" + sfx, l8(seed, level), NONE, NONE);
                expect("L9 animation" + sfx, l9(seed, level), NONE, NONE);
                expect("L10 eat bow" + sfx, l10(seed, level), NONE, NONE);
                expect("L11a backward bridge" + sfx, bridge(seed, level, 0.21, 1f, false, 180f), NONE, NONE);
                expect("L11b speed2 bridge" + sfx, bridge(seed, level, 0.29, 1.4f, false, 180f), NONE, NONE);
                expect("L11c telly" + sfx, l11telly(seed, level), NONE, NONE);
                expect("L11d diagonal" + sfx, l11diag(seed, level), NONE, NONE);
                expect("L11e sneak bridge" + sfx, bridge(seed, level, 0.06, 1f, false, 180f), NONE, NONE);
                expect("L12 diagonal sprint" + sfx, l12(seed, level), NONE, NONE);
                expect("L13 turns" + sfx, l13(seed, level), NONE, NONE);
                expect("L14 ladder" + sfx, l14(seed, level), NONE, NONE);
                expect("L15 lag" + sfx, l15(seed, level), NONE, NONE);
                expect("L15b air lag" + sfx, l15air(seed, level), NONE, NONE);
                expect("L16 jump boost" + sfx, l16(seed, level), NONE, NONE);
                expect("L17 fall" + sfx, l17(seed, level), NONE, NONE);
                expect("L18 velocity" + sfx, l18(seed, level), NONE, NONE);
                expect("L19 multi hit" + sfx, l19(seed, level), NONE, NONE);
                expect("L8b blockhit half bunched" + sfx, l8(seed, level, 0.5), NONE, NONE);
                expect("L20 sprint god bridge" + sfx, bridge(seed, level, 0.281, 1f, true, 0f), NONE, NONE);
                expect("L21 diagonal sprint bridge" + sfx, l21(seed, level), NONE, NONE);
                expect("L22 head hitter" + sfx, l22(seed, level, 0.46, 1f), NONE, NONE);
                expect("L22b head hitter speed2" + sfx, l22(seed, level, 0.64, 1.4f), NONE, NONE);
                expect("L23 high ping victim" + sfx, l23(seed, level), NONE, NONE);
                expect("L24 eat sprint flag kept" + sfx, l24(seed, level), NONE, NONE);
                expect("L25 eat hit eat" + sfx, l25(seed, level, 0.3), NONE, NONE);
                expect("L25b eat hit eat half bunched" + sfx, l25(seed, level, 0.5), NONE, NONE);
                expect("L26 bow punch" + sfx, l26(seed, level, 0.3), NONE, NONE);
                expect("L27 stale eat flag" + sfx, l27(seed, level), NONE, NONE);
                expect("L28 fall while eating" + sfx, l28(seed, level), NONE, NONE);
                expect("L8c blockhit moving knockback half bunched" + sfx, l8(seed, level, 0.5, 0.2), NONE, NONE);
                expect("L29 stuck 1.9+ sword block" + sfx, l29(seed, level), NONE, NONE);
                expect("L31 jump tower" + sfx, l31(seed, level, 10, 1f), NONE, NONE);
                expect("L31b fast jump tower" + sfx, l31(seed, level, 8, 1f), NONE, NONE);
                expect("L31c jump boost tower" + sfx, l31(seed, level, 5, 1.45f), NONE, NONE);
            }
        }
        // a replay at an unknown speed: only Omni Sprint (direction) is judged; the legit ones played
        // at 2x and 0.5x too (twice / half the distance per tick)
        replaySubset = true;
        for (int level = 0; level <= 1; level++) {
            for (long seed = 1; seed <= 2; seed++) {
                String sfx = " replay lv" + level + " s" + seed;
                expect("R-L1 sprint" + sfx, l1(seed, level), NONE, NONE);
                expect("R-L1 sprint 2x" + sfx, l1(seed, level, 0.56), NONE, NONE);
                expect("R-L2 bhop 2x" + sfx, bhop(seed, level, 0.70, 1f), NONE, NONE);
                expect("R-L5 knockback" + sfx, l5(seed, level), NONE, NONE);
                expect("R-L8 blockhit" + sfx, l8(seed, level, 0.5), NONE, NONE);
                expect("R-L9 animation" + sfx, l9(seed, level), NONE, NONE);
                expect("R-L10 eat bow" + sfx, l10(seed, level), NONE, NONE);
                expect("R-L11c telly" + sfx, l11telly(seed, level), NONE, NONE);
                expect("R-L12 diagonal sprint" + sfx, l12(seed, level), NONE, NONE);
                expect("R-L13 turns" + sfx, l13(seed, level), NONE, NONE);
                expect("R-L13 turns 0.5x" + sfx, l13slow(seed, level), NONE, NONE);
                expect("R-L25 eat hit eat" + sfx, l25(seed, level, 0.5), NONE, NONE);
                expect("R-L20 god bridge" + sfx, bridge(seed, level, 0.281, 1f, true, 0f), NONE, NONE);
                expect("R-C2 noslow (off)" + sfx, c2(seed, level), NONE, NONE);
                expect("R-C6 speed (off)" + sfx, c6(seed, level), NONE, NONE);
                expect("R-C1 sword autoblock (off)" + sfx, c1(seed, level), NONE, NONE);
                expect("R-C11 moving autoblock (off)" + sfx, c11(seed, level), NONE, NONE);
                expect("R-C12 tower (off)" + sfx, c12(seed, level), NONE, NONE);
                expect("R-L29 stuck 1.9+ sword block" + sfx, l29(seed, level), NONE, NONE);
            }
        }
        for (int level = 0; level <= 1; level++) {
            String sfx = " replay lv" + level;
            expect("R-C4 omnisprint" + sfx, c4(5, level), EnumSet.of(Check.OMNISPRINT), NONE);
            // hits while eating count ticks (an eat run, a window): not judged at an unknown speed either
            expect("R-C9 aura while eating (off)" + sfx, c9(5, level), NONE, NONE);
        }
        replaySubset = false;
        for (int level = 0; level <= 1; level++) {
            String sfx = " lv" + level;
            expect("C1 autoblock" + sfx, c1(5, level), EnumSet.of(Check.AUTOBLOCK), NONE);
            expect("C2 noslow" + sfx, c2(5, level), EnumSet.of(Check.NOSLOW), NONE);
            expect("C3 scaffold sprint" + sfx, c3(5, level), EnumSet.of(Check.SCAFFOLD), EnumSet.of(Check.OMNISPRINT));
            expect("C3b scaffold fast" + sfx, bridge(5, level, 0.34, 1f, false, 180f), EnumSet.of(Check.SCAFFOLD), NONE);
            expect("C3c scaffold many blocks" + sfx, c3c(5, level), EnumSet.of(Check.SCAFFOLD), NONE);
            expect("C4 omnisprint" + sfx, c4(5, level), EnumSet.of(Check.OMNISPRINT), NONE);
            expect("C5 velocity" + sfx, c5(5, level), EnumSet.of(Check.VELOCITY), NONE);
            expect("C5b velocity vertical kept" + sfx, c5b(5, level), EnumSet.of(Check.VELOCITY), NONE);
            expect("C6 speed" + sfx, c6(5, level), EnumSet.of(Check.SPEED), NONE);
            expect("C7 fly" + sfx, c7(5, level), EnumSet.of(Check.FLY), NONE);
            expect("C8 killaura" + sfx, c8(5, level), EnumSet.of(Check.KILLAURA), NONE);
            expect("C9 aura while eating" + sfx, c9(5, level), EnumSet.of(Check.AUTOBLOCK), NONE);
            expect("C10 jump noslow sprint flag" + sfx, c10(5, level, 2), EnumSet.of(Check.NOSLOW), NONE);
            expect("C10b bow noslow sprint flag" + sfx, c10(5, level, 3), EnumSet.of(Check.NOSLOW), NONE);
            // moving aura-autoblock: only on normal (careful keeps the speed limit for 1.9+ clients)
            expect("C11 moving aura autoblock" + sfx, c11(5, level), level == 1 ? EnumSet.of(Check.AUTOBLOCK) : NONE, NONE);
            expect("C12 tower scaffold" + sfx, c12(5, level), EnumSet.of(Check.SCAFFOLD), NONE);
        }
        LOG.info("ac synth done pass=" + pass + " fail=" + fail);
    }

    // ================================================================ legit

    static Sim l1(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        float dir = 0;
        for (int i = 0; i < 600; i++) {
            dir += (float) (s.r.nextGaussian() * 2);
            s.walk(0.28, dir, 0);
        }
        return s;
    }

    /** Sprint-jumping: 12-tick arcs 1.25 high, on the ground only when landing. */
    static Sim bhop(long seed, int level, double speed, float mul) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        s.mul = mul;
        float dir = 30;
        for (int i = 0; i < 600; i++) {
            int ph = i % 12;
            double yOff = 1.25 * Math.sin(Math.PI * ph / 12.0);
            s.ground = ph == 0;
            s.support = ph == 0 || yOff < 0.25;
            s.supportNear = yOff < 1.0;
            s.y = 100 + yOff;
            s.walk(speed, dir, 0);
        }
        return s;
    }

    static Sim l4(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        s.slippery = true;
        for (int i = 0; i < 400; i++) s.walk(0.9, 90, 0);
        return s;
    }

    static Sim l5(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        for (int i = 0; i < 600; i++) {
            if (i % 15 == 0) s.t.hurt(s.tick);
            if (i % 15 < 6) {
                s.ground = false;
                s.support = false;
                s.walk(0.8, 180, 180);   // knocked back: moves backwards relative to where it looks
            } else {
                s.ground = true;
                s.support = true;
                s.walk(0.28, 0, 0);
            }
        }
        return s;
    }

    static Sim l6(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        for (int i = 0; i < 600; i++) {
            if (i % 60 == 59) {
                s.t.teleport(s.tick);
                s.step(20, 0, 0);
            } else {
                s.walk(0.28, 270, 0);
            }
        }
        return s;
    }

    static Sim l7(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        s.idle(60);
        for (int k = 0; k < 5; k++) {
            s.t.hurt(s.tick);
            for (int i = 0; i < 30; i++) {
                s.support = false;
                s.supportNear = false;
                s.ground = false;
                double dy = i < 15 ? 0.4 : -0.4;
                s.yaw = 0;
                s.step(0, dy, 0.4);
            }
            s.support = s.supportNear = s.ground = true;
            for (int i = 0; i < 40; i++) s.walk(0.28, 0, 0);
        }
        return s;
    }

    /** Legit block-hitting: the sword goes down for 1-2 ticks around each hit (30% of the hits bunched by lag). */
    static Sim l8(long seed, int level) {
        return l8(seed, level, 0.3);
    }

    /** Legit block-hitting with a share of the drops never seen (merged by the server or the network). */
    static Sim l8(long seed, int level, double bunchedShare) {
        return l8(seed, level, bunchedShare, 0.05);
    }

    /** Block-hitting while moving (pushed around by knockback: hurt every 10 ticks, so 0.2 b/t while "using"). */
    static Sim l8(long seed, int level, double bunchedShare, double speed) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.idle(60);
        for (int h = 0; h < 40; h++) {
            boolean bunched = s.r.nextDouble() < bunchedShare;
            int release = 1 + s.r.nextInt(2);
            for (int i = 0; i < 5; i++) {
                boolean hitTick = i == 3;
                s.using = bunched || !(i == 3 || (release == 2 && i == 2));
                if (hitTick) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                if (speed > 0.1 && i == 0 && h % 2 == 0) s.t.hurt(s.tick);
                s.walk(speed, speed > 0.1 ? h * 37f : 0f, 0);
            }
        }
        s.idle(10);
        return s;
    }

    /**
     * A 1.9+ client on Hypixel stuck "blocking": the flag stays on while it sprints and hits; it only ends when the
     * item is switched (sometimes the flag drop comes one tick before the new item). It right-clicks with the
     * sword again after switching back.
     */
    static Sim l29(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.sprint = true;
        s.idle(60);
        for (int k = 0; k < 8; k++) {
            s.using = true;
            int len = 60 + s.r.nextInt(120);
            for (int i = 0; i < len; i++) {
                if (i % 10 == 5) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                s.walk(0.28, k * 50f + i, 0);
            }
            s.using = false;
            if (k % 2 == 1) s.walk(0.28, 0, 0);   // the drop one tick before the new item
            s.held = 4;
            for (int i = 0; i < 4 + s.r.nextInt(20); i++) s.walk(0.28, 0, 0);
            s.held = 1;
            for (int i = 0; i < 1 + s.r.nextInt(10); i++) {
                if (i % 10 == 5) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                s.walk(0.28, 0, 0);
            }
        }
        s.idle(20);
        return s;
    }

    /** A legit jump-tower: one block per jump (about 10 ticks), sometimes with Jump Boost (a visible effect). */
    static Sim l31(long seed, int level, int ticksPerBlock, float mul) {
        Sim s = new Sim(seed, level, true);
        s.held = 4;
        s.mul = mul;
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            for (int b = 0; b < 16; b++) {
                double rise = 1.0 / ticksPerBlock;
                for (int i = 0; i < ticksPerBlock; i++) {
                    if (i == ticksPerBlock / 2) {
                        s.t.swing(s.tick);
                        s.t.placedBelow(s.tick, 0, (int) Math.floor(s.y), 0);
                    }
                    s.ground = i == 0;
                    s.step(0, rise, 0);
                }
            }
            s.idle(40);
        }
        return s;
    }

    // ================================================================ cheats (new)

    /**
     * KillAura with AutoBlock and NoSlow: strafes at 0.25 b/t with the sword up the whole fight, hits every 10 ticks;
     * between fights the sword goes down (the flag drops with the sword in hand).
     */
    static Sim c11(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.sprint = true;
        s.idle(60);
        for (int f = 0; f < 6; f++) {
            s.using = true;
            for (int i = 0; i < 130; i++) {
                if (i % 10 == 5) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                s.walk(0.25, f * 90f + i * 3f, 90f);
            }
            s.using = false;
            for (int i = 0; i < 40; i++) s.walk(0.28, f * 90f, 0);
        }
        s.idle(20);
        return s;
    }

    /** Tower scaffold: a block under the feet every 4 ticks, rising straight up, three towers of 12. */
    static Sim c12(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 4;
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            for (int b = 0; b < 12; b++) {
                for (int i = 0; i < 4; i++) {
                    if (i == 1) {
                        s.t.swing(s.tick);
                        s.t.placedBelow(s.tick, 0, (int) Math.floor(s.y), 0);
                    }
                    s.ground = i == 0;
                    s.step(0, 0.25, 0);
                }
            }
            s.idle(40);
        }
        return s;
    }

    static Sim l9(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.using = true;
        for (int i = 0; i < 400; i++) {
            if (i % 2 == 0) s.t.swing(s.tick);
            s.walk(0.04, 0, 0);
        }
        return s;
    }

    static Sim l10(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        // eat while walking
        s.held = 2;
        for (int k = 0; k < 3; k++) {
            s.using = true;
            for (int i = 0; i < 32; i++) s.walk(0.043, 0, 0);
            s.using = false;
            s.sprint = true;
            for (int i = 0; i < 30; i++) s.walk(0.28, 0, 0);
            s.sprint = false;
        }
        // draw a bow with Speed II
        s.held = 3;
        s.mul = 1.4f;
        for (int k = 0; k < 3; k++) {
            s.using = true;
            for (int i = 0; i < 40; i++) s.walk(0.06, 90, 0);
            s.using = false;
            for (int i = 0; i < 20; i++) s.walk(0.2, 90, 0);
        }
        s.mul = 1f;
        // eat right after a sprint jump: momentum fades (air x0.91, ground x0.546)
        s.held = 2;
        for (int k = 0; k < 3; k++) {
            s.sprint = true;
            for (int i = 0; i < 20; i++) s.walk(0.28, 0, 0);
            double v = 0.35;
            s.sprint = false;
            s.using = true;
            for (int i = 0; i < 32; i++) {
                boolean air = i < 6;
                s.ground = !air;
                s.support = !air || i == 5;
                s.y = 100 + (air ? 0.6 * Math.sin(Math.PI * (i + 6) / 12.0) : 0);
                v = air ? v * 0.91 + 0.004 : v * 0.546 + 0.0196;
                s.yaw = 0;
                s.step(0, 0, v);
            }
            s.using = false;
            s.ground = s.support = true;
        }
        return s;
    }

    /**
     * Bridging along +x: moving at a speed, head turned headOff away from the direction, a block placed under the
     * player at y 99 each time it enters a new column. sprint = the sprint flag.
     */
    /** Walking backwards at 0.2 b/t, 12 blocks a second under the player (rule b). */
    static Sim c3c(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int run = 0; run < 2; run++) {
            for (int i = 0; i < 80; i++) {
                s.walk(0.2, 270, 180);
                if (i % 5 == 0 || i % 5 == 2 || i % 5 == 4) s.t.placedBelow(s.tick, (int) Math.floor(s.x), 99, 0);
            }
            s.idle(100);
        }
        return s;
    }

    static Sim bridge(long seed, int level, double speed, float mul, boolean sprint, float headOff) {
        Sim s = new Sim(seed, level, true);
        s.mul = mul;
        s.idle(60);
        for (int run = 0; run < 2; run++) {
            s.sprint = sprint;
            int col = (int) Math.floor(s.x);
            int placed = 0;
            while (placed < 30) {
                s.walk(speed, 270, headOff);   // yaw 270 = +x
                int c = (int) Math.floor(s.x);
                if (c != col) {
                    col = c;
                    placed++;
                    s.t.swing(s.tick);
                    s.t.placedBelow(s.tick, c, 99, 0);
                }
            }
            s.sprint = false;
            s.idle(100);
        }
        return s;
    }

    /** Telly bridging: sprint-jumps forward, turns around in the air to place, y goes up and down. */
    static Sim l11telly(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        s.sprint = true;
        int col = (int) Math.floor(s.x);
        for (int i = 0; i < 400; i++) {
            int ph = i % 12;
            double yOff = 1.25 * Math.sin(Math.PI * ph / 12.0);
            s.ground = ph == 0;
            s.support = ph == 0 || yOff < 0.25;
            s.y = 100 + yOff;
            s.walk(0.33, 270, ph >= 3 && ph <= 9 ? 180 : 0);
            int c = (int) Math.floor(s.x);
            if (c != col) {
                col = c;
                s.t.placedBelow(s.tick, c, 99, 0);
            }
        }
        return s;
    }

    /** Diagonal bridging: about 6 blocks a second, walking speed. */
    static Sim l11diag(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int i = 0; i < 400; i++) {
            s.walk(0.216, 225, 180);
            if (i % 10 == 0 || i % 10 == 3 || i % 10 == 7) s.t.placedBelow(s.tick, (int) Math.floor(s.x), 99, (int) Math.floor(s.z));
        }
        return s;
    }

    /** Diagonal god bridging at sprint speed, facing forward: a block for each new x and each new z column (about 8/s). */
    static Sim l21(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int run = 0; run < 2; run++) {
            s.sprint = true;
            int cx = (int) Math.floor(s.x), cz = (int) Math.floor(s.z);
            for (int i = 0; i < 160; i++) {
                s.walk(0.281, 225, 0);
                int nx = (int) Math.floor(s.x), nz = (int) Math.floor(s.z);
                if (nx != cx) {
                    cx = nx;
                    s.t.swing(s.tick);
                    s.t.placedBelow(s.tick, nx, 99, nz);
                }
                if (nz != cz) {
                    cz = nz;
                    s.t.swing(s.tick);
                    s.t.placedBelow(s.tick, nx, 99, nz);
                }
            }
            s.sprint = false;
            s.idle(100);
        }
        return s;
    }

    /** Sprint-jumping under a block 2 high: short hops, faster than on open ground. */
    static Sim l22(long seed, int level, double speed, float mul) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        s.mul = mul;
        s.ceiling = true;
        for (int i = 0; i < 600; i++) {
            int ph = i % 6;
            double yOff = 0.2 * Math.sin(Math.PI * ph / 6.0);
            s.ground = ph == 0;
            s.support = true;
            s.y = 100 + yOff;
            s.walk(speed, 0, 0);
        }
        return s;
    }

    /**
     * The user's hits every 12 ticks on a victim with 750 ms ping: each knockback shows up 12-18 ticks after its
     * hurt (later than the next hit).
     */
    static Sim l23(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        int[] kbAt = new int[40];
        int kbN = 0;
        double v = 0;
        for (int h = 0; h < 20; h++) {
            for (int i = 0; i < 12; i++) {
                if (i == 0) {
                    s.t.hurt(s.tick);
                    s.t.userHit(0, 1, false, false, false, 15);
                    kbAt[kbN++] = s.tick + 12 + s.r.nextInt(7);
                }
                for (int k = 0; k < kbN; k++) if (kbAt[k] == s.tick) v = 0.4;
                s.yaw = 180;
                s.step(0, 0, v > 0 ? v : -0.05);   // walks back to the user between knockbacks
                v *= 0.546;
                if (v < 0.005) v = 0;
            }
        }
        s.idle(60);
        return s;
    }

    static Sim l12(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        for (int i = 0; i < 600; i++) s.walk(0.28, 45, 45);   // W+A: moves 45 degrees off where it looks
        return s;
    }

    /** Sprinting with real ground momentum, turning around every 30 ticks. */
    static Sim l13(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        double vx = 0, vz = 0;
        float look = 0;
        for (int i = 0; i < 600; i++) {
            if (i % 30 == 0) look += 180;
            double ax = -Math.sin(Math.toRadians(look)) * 0.127, az = Math.cos(Math.toRadians(look)) * 0.127;
            vx = vx * 0.546 + ax;
            vz = vz * 0.546 + az;
            s.yaw = look;
            s.step(vx, 0, vz);
        }
        return s;
    }

    static Sim l14(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        s.climb = true;
        s.support = s.supportNear = s.ground = false;
        for (int i = 0; i < 60; i++) s.step(0, 0.12, 0);
        s.climb = false;
        s.support = s.supportNear = s.ground = true;
        s.idle(60);
        return s;
    }

    static Sim l15(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        for (int k = 0; k < 6; k++) {
            for (int i = 0; i < 40; i++) s.walk(0.28, 0, 0);
            s.silent = true;
            for (int i = 0; i < 30; i++) s.walk(0.2, 0, 0);
            s.silent = false;
        }
        s.updEvery = 5;
        for (int i = 0; i < 300; i++) s.walk(0.28, 0, 0);
        return s;
    }

    /** Lag while in the air: the position stays where it was, nothing arrives for 2 s. */
    static Sim l15air(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int k = 0; k < 4; k++) {
            s.support = s.supportNear = s.ground = false;
            s.step(0.2, 1.2, 0);
            s.silent = true;
            for (int i = 0; i < 45; i++) s.step(0, 0, 0);
            s.silent = false;
            s.support = s.supportNear = s.ground = true;
            s.step(0, -1.2, 0);
            s.idle(60);
        }
        return s;
    }

    static Sim l16(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int i = 0; i < 400; i++) {
            int ph = i % 21;
            double yOff = 3 * Math.sin(Math.PI * ph / 20.0);
            s.ground = ph == 0;
            s.support = yOff < 0.25;
            s.supportNear = yOff < 1.0;
            s.y = 100 + yOff;
            s.walk(0.25, 0, 0);
        }
        return s;
    }

    static Sim l17(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            double vy = 0;
            s.support = s.supportNear = s.ground = false;
            for (int i = 0; i < 40; i++) {
                vy = (vy - 0.08) * 0.98;
                s.step(0.1, vy, 0);
            }
            s.support = s.supportNear = s.ground = true;
            s.idle(60);
        }
        return s;
    }

    /**
     * The user's hits on a legit player: knocked back away (0.4, rising 0.35) after a 0-8 tick delay, sometimes
     * while running at the user; hits against a wall; hits on a lagging player.
     */
    static Sim l18(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        // the user stands at z = -3, the victim at z = 0: knockback goes to +z
        for (int h = 0; h < 30; h++) {
            boolean wall = h >= 20 && h < 25, lag = h >= 25;
            boolean running = h % 3 == 0;
            double runV = running ? -0.28 : 0;
            s.step(0, 0, runV);
            s.t.hurt(s.tick);
            s.t.userHit(0, 1, wall, false, false, 0);
            int delay = s.r.nextInt(9);
            double v = 0, vy = 0, yy = 0;
            s.silent = lag;
            for (int i = 0; i < 24; i++) {
                if (i == delay && !wall) {
                    v = runV / 2 + 0.4;
                    vy = 0.36;
                }
                if (i < delay) v = runV;
                else if (!wall) v = v * 0.91 - (running ? 0.026 : 0);
                yy = Math.max(0, yy + vy);
                vy = yy > 0 ? (vy - 0.08) * 0.98 : 0;
                s.support = yy < 0.25;
                s.ground = yy == 0;
                s.yaw = 180;
                s.step(0, 0, wall ? 0 : v);
                s.y = 100 + yy;
            }
            s.silent = false;
            s.support = s.ground = true;
            s.y = 100;
            for (int i = 0; i < 10; i++) s.walk(0.15, 180, 0);
        }
        return s;
    }

    static Sim l19(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.idle(60);
        for (int k = 0; k < 12; k++) {
            s.t.swing(s.tick);
            s.t.hitLanded(s.tick, 2, 0f);
            s.step(0, 0, 0);
            s.t.hitLanded(s.tick, 3, 40f);
            s.idle(40);
        }
        return s;
    }

    /** Sprinting at another speed (a replay played faster: 0.56 = 2x). */
    static Sim l1(long seed, int level, double speed) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        float dir = 0;
        for (int i = 0; i < 600; i++) {
            dir += (float) (s.r.nextGaussian() * 2);
            s.walk(speed, dir, 0);
        }
        return s;
    }

    /** Turning around every 60 ticks with ground momentum, at half playback speed (half the distance per tick). */
    static Sim l13slow(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        double vx = 0, vz = 0, f = Math.sqrt(0.546);
        float look = 0;
        for (int i = 0; i < 600; i++) {
            if (i % 60 == 0) look += 180;
            double a = 0.14 * (1 - f);
            double ax = -Math.sin(Math.toRadians(look)) * a, az = Math.cos(Math.toRadians(look)) * a;
            vx = vx * f + ax;
            vz = vz * f + az;
            s.yaw = look;
            s.step(vx, 0, vz);
        }
        return s;
    }

    /**
     * A newer client that keeps the sprint flag while eating: walking while eating (0.2x input), then sprint-jumping
     * while eating (a jump adds 0.2 b/t, air x0.91, ground x0.546), with and without Speed II.
     */
    static Sim l24(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        s.held = 2;
        s.sprint = true;
        for (int k = 0; k < 6; k++) {
            s.mul = k % 2 == 0 ? 1f : 1.45f;
            s.using = true;
            for (int i = 0; i < 32; i++) s.walk(0.056 * s.mul, 0, 0);
            s.using = false;
            for (int i = 0; i < 20; i++) s.walk(0.28 * s.mul, 0, 0);
            // jump-eating: the jump every 12 ticks at a phase that changes with the seed
            s.using = true;
            double v = 0.28 * s.mul;
            int off = s.r.nextInt(12);
            for (int i = 0; i < 32; i++) {
                int ph = (i + off) % 12;
                double yOff = 1.25 * Math.sin(Math.PI * ph / 12.0);
                boolean ground = ph == 0;
                if (ground) v = v * 0.546 + 0.026 * s.mul + 0.2;
                else v = v * 0.91 + 0.0052;
                s.ground = ground;
                s.support = ground || yOff < 0.25;
                s.y = 100 + yOff;
                s.yaw = 0;
                s.step(0, 0, v);
            }
            s.using = false;
            s.ground = s.support = true;
            s.y = 100;
            for (int i = 0; i < 20; i++) s.walk(0.28, 0, 0);
        }
        s.mul = 1f;
        return s;
    }

    /**
     * Eating in a fight: eats 7-20 ticks, stops, hits, eats again (a share of the stop-hit-eat merged into one
     * server tick, so the flag never drops); now and then an eat is finished (32 ticks).
     */
    static Sim l25(long seed, int level, double bunchedShare) {
        Sim s = new Sim(seed, level, true);
        s.held = 2;
        s.idle(60);
        for (int h = 0; h < 40; h++) {
            int e = 7 + s.r.nextInt(14);
            s.using = true;
            for (int i = 0; i < e; i++) s.walk(0.05, 0, 0);
            boolean bunched = s.r.nextDouble() < bunchedShare;
            if (bunched) {
                s.t.swing(s.tick);
                s.t.hitLanded(s.tick, 2, 0f);
                s.walk(0.05, 0, 0);
            } else {
                s.using = false;
                int rel = 1 + s.r.nextInt(2);
                for (int i = 0; i < rel; i++) {
                    if (i == rel - 1) {
                        s.t.swing(s.tick);
                        s.t.hitLanded(s.tick, 2, 0f);
                    }
                    s.walk(0.1, 0, 0);
                }
            }
            if (s.r.nextDouble() < 0.3) {
                // finishes this eat: 32 ticks after the last (re)start
                s.using = true;
                for (int i = 0; i < 32; i++) s.walk(0.05, 0, 0);
                s.using = false;
                s.count--;
                s.idle(4);
            }
        }
        s.using = false;
        s.idle(20);
        return s;
    }

    /** Shooting a bow and punching in between (a share of "shoot, punch, draw again" merged into one tick). */
    static Sim l26(long seed, int level, double bunchedShare) {
        Sim s = new Sim(seed, level, true);
        s.held = 3;
        s.idle(60);
        for (int h = 0; h < 40; h++) {
            s.using = true;
            int d = 10 + s.r.nextInt(16);
            for (int i = 0; i < d; i++) s.walk(0.04, 0, 0);
            if (s.r.nextDouble() < bunchedShare) {
                s.t.swing(s.tick);
                s.t.hitLanded(s.tick, 2, 0f);
                s.walk(0.04, 0, 0);
            } else {
                s.using = false;
                s.walk(0.1, 0, 0);
                s.t.swing(s.tick);
                s.t.hitLanded(s.tick, 2, 0f);
                s.walk(0.1, 0, 0);
            }
        }
        s.using = false;
        s.idle(20);
        return s;
    }

    /** The server never clears the eating flag after an eat: sprinting and fighting with a stale flag. */
    static Sim l27(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 2;
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            s.using = true;
            s.sprint = false;
            for (int i = 0; i < 32; i++) s.walk(0.043, 0, 0);
            s.sprint = true;   // the eat is over, the flag stays
            for (int i = 0; i < 80; i++) {
                if (i % 10 == 5) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                s.walk(0.28, 0, 0);
            }
            s.using = false;
            s.sprint = false;
            s.idle(10);
        }
        return s;
    }

    /** Sprint-jumping off an edge and eating while falling (sprint flag kept, momentum fades x0.91 in the air). */
    static Sim l28(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 2;
        s.idle(60);
        for (int k = 0; k < 4; k++) {
            s.mul = k % 2 == 0 ? 1f : 1.45f;
            double v = k % 2 == 0 ? 0.6 : 0.85, vy = 0.42;
            s.sprint = true;
            s.using = true;
            s.support = s.supportNear = s.ground = false;
            for (int i = 0; i < 32; i++) {
                v = v * 0.91;
                vy = (vy - 0.08) * 0.98;
                s.yaw = 0;
                s.step(0, vy, v);
            }
            s.using = false;
            s.sprint = false;
            s.support = s.supportNear = s.ground = true;
            s.idle(60);
        }
        s.mul = 1f;
        return s;
    }

    // ================================================================ cheats

    /** KillAura while eating: keeps hitting every 10 ticks through whole 32-tick eats. */
    static Sim c9(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 2;
        s.idle(60);
        for (int k = 0; k < 4; k++) {
            s.using = true;
            for (int i = 0; i < 32; i++) {
                if (i % 10 == 5) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                s.walk(0.1, 0, 0);
            }
            s.using = false;
            s.count--;   // the eat finished
            s.idle(3);
        }
        s.idle(20);
        return s;
    }

    /** NoSlow while sprint-jumping: the sprint flag stays on and it keeps bhop speed while eating / drawing a bow. */
    static Sim c10(long seed, int level, int held) {
        Sim s = new Sim(seed, level, true);
        s.held = (byte) held;
        s.sprint = true;
        s.idle(60);
        int n = held == 2 ? 32 : 60;
        for (int k = 0; k < 3; k++) {
            s.using = true;
            for (int i = 0; i < n; i++) {
                int ph = i % 12;
                double yOff = 1.25 * Math.sin(Math.PI * ph / 12.0);
                s.ground = ph == 0;
                s.support = ph == 0 || yOff < 0.25;
                s.supportNear = yOff < 1.0;
                s.y = 100 + yOff;
                s.walk(0.33, 0, 0);
            }
            s.using = false;
            for (int i = 0; i < 10; i++) s.walk(0.33, 0, 0);
        }
        return s;
    }

    static Sim c1(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.using = true;
        s.idle(60);
        for (int burst = 0; burst < 2; burst++) {
            for (int i = 0; i < 60; i++) {
                if (i % 2 == 0) {
                    s.t.swing(s.tick);
                    s.t.hitLanded(s.tick, 2, 0f);
                }
                s.walk(0.04, 0, 0);
            }
            s.idle(400);
        }
        return s;
    }

    static Sim c2(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 2;   // food (swords are not judged)
        s.sprint = true;
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            s.using = true;
            for (int i = 0; i < 60; i++) s.walk(0.28, 0, 0);
            s.using = false;
            for (int i = 0; i < 40; i++) s.walk(0.28, 0, 0);
        }
        return s;
    }

    static Sim c3(long seed, int level) {
        return bridge(seed, level, 0.28, 1f, true, 180f);
    }

    static Sim c4(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < 60; i++) s.walk(0.28, 180, 180);
            for (int i = 0; i < 30; i++) s.walk(0.28, 0, 0);
        }
        return s;
    }

    static Sim c5(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int h = 0; h < 10; h++) {
            s.step(0, 0, 0);
            s.t.hurt(s.tick);
            s.t.userHit(0, 1, false, false, false, 0);
            for (int i = 0; i < 24; i++) {
                s.yaw = 180 + (float) (s.r.nextGaussian() * 20);
                s.step(0, 0, 0);
            }
        }
        return s;
    }

    /** The common cheat: no horizontal knockback, the vertical part kept (it rises 1.25 and falls back). */
    static Sim c5b(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int h = 0; h < 10; h++) {
            s.step(0, 0, 0);
            s.t.hurt(s.tick);
            s.t.userHit(0, 1, false, false, false, 0);
            double yy = 0, vy = 0.42;
            for (int i = 0; i < 24; i++) {
                yy = Math.max(0, yy + vy);
                vy = yy > 0 ? (vy - 0.08) * 0.98 : 0;
                s.support = yy < 0.25;
                s.ground = yy == 0;
                s.yaw = 180 + (float) (s.r.nextGaussian() * 20);
                s.y = 100 + yy;
                s.step(0, 0, 0);
            }
            s.support = s.ground = true;
            s.y = 100;
        }
        return s;
    }

    static Sim c6(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.sprint = true;
        s.idle(60);
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < 60; i++) s.walk(0.65, 0, 0);
            for (int i = 0; i < 40; i++) s.walk(0.28, 0, 0);
        }
        return s;
    }

    static Sim c7(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.idle(60);
        for (int k = 0; k < 2; k++) {
            s.support = s.supportNear = s.ground = false;
            s.y = 103;
            for (int i = 0; i < 80; i++) {
                s.y = 103 + (s.r.nextDouble() * 2 - 1) * 0.02;
                s.walk(0.3, 0, 0);
            }
            s.y = 100;
            s.support = s.supportNear = s.ground = true;
            s.idle(60);
        }
        return s;
    }

    static Sim c8(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 1;
        s.idle(60);
        for (int k = 0; k < 2; k++) {
            for (int e = 0; e < 4; e++) {
                s.t.swing(s.tick);
                s.t.hitLanded(s.tick, 2, 0f);
                s.step(0, 0, 0);
                s.t.hitLanded(s.tick, 3, 150f);
                s.idle(99);
            }
            s.idle(200);
        }
        return s;
    }
}
