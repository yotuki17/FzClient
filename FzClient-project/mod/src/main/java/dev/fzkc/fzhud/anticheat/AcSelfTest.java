package dev.fzkc.fzhud.anticheat;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Dev checks of the cheat detection (the Mellow-style checks in Checks), no world needed. Made-up and recorded
 * players are played through Puppet, a model of what a vanilla 1.8.9 EntityOtherPlayerMP shows after the packets
 * it gets, and the real production checks (Checks.tick) judge them.
 *
 * acsynth (-Dfzclient.uitest=acsynth): cases that must flag and boundary cases that must not, from the behaviour
 * spec ("PASS ac ..." / "FAIL ac ..." and "ac synth done pass=N fail=M"); then the old legit movement scenarios as
 * a report only ("REPORT ac legacy ...": how many the Mellow checks would flag, never a failure).
 *
 * acrec (-Dfzclient.uitest=acrec -Dfzclient.acrec=<file>): a /fzac rec CSV played back; each player's final
 * violation levels and alerts are logged; -Dfzclient.acrecwant = "name:EG" (default "ddoozy:EG") must be flagged.
 */
public final class AcSelfTest {
    private AcSelfTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;

    /**
     * One EntityOtherPlayerMP as vanilla 1.8.9 moves it: a move packet sets a target that the entity glides to over
     * 3 ticks (posX += (target - posX) / increments; prevPosX = the position before the step), a swing packet starts
     * the 6-tick arm swing (EntityLivingBase.swingItem / updateArmSwingProgress), a hurt sets hurtTime 10 that counts
     * down, and the flags come straight from the metadata. One client tick: the packets arrive, the checks read the
     * entity (tick start), then the entity updates.
     */
    static final class Puppet {
        double x, y, z, prevX, prevY, prevZ, tx, ty, tz;
        float yaw, pitch, tyaw, tpitch;
        int inc;
        boolean swinging;
        int swingInt;
        float swingProgress;
        int hurtTime;
        boolean sneak, sprint, using, riding;
        /** Held item: 0 none, 1 sword, 2 food, 3 bow, 4 a block, 5 anything else. */
        int held;

        void spawn(double nx, double ny, double nz, float nyaw, float npitch) {
            x = prevX = tx = nx;
            y = prevY = ty = ny;
            z = prevZ = tz = nz;
            yaw = tyaw = nyaw;
            pitch = tpitch = npitch;
            inc = 0;
        }

        /** A move / look / teleport packet. */
        void move(double nx, double ny, double nz, float nyaw, float npitch) {
            tx = nx;
            ty = ny;
            tz = nz;
            tyaw = nyaw;
            tpitch = npitch;
            inc = 3;
        }

        /**
         * Dev comparison only (-Dfzclient.acswing6=true): the simpler swing of the task notes, swinging and
         * swingProgress > 0 on exactly the 6 ticks from the swing packet (vanilla: swinging 7 checks, progress > 0 on 5).
         */
        static final boolean SWING6 = Boolean.getBoolean("fzclient.acswing6");
        int swingLeft;

        void swing() {
            if (SWING6) {
                if (swingLeft <= 3) swingLeft = 6;
                swinging = true;
                swingProgress = (7 - swingLeft) / 6f;
                return;
            }
            if (!swinging || swingInt >= 3 || swingInt < 0) {
                swingInt = -1;
                swinging = true;
            }
        }

        void hurt() {
            hurtTime = 10;
        }

        void update() {
            prevX = x;
            prevY = y;
            prevZ = z;
            if (hurtTime > 0) hurtTime--;
            if (inc > 0) {
                x += (tx - x) / inc;
                y += (ty - y) / inc;
                z += (tz - z) / inc;
                yaw += (float) Checks.wrap(tyaw - yaw) / inc;
                pitch += (tpitch - pitch) / inc;
                inc--;
            }
            if (SWING6) {
                if (swingLeft > 0) swingLeft--;
                swinging = swingLeft > 0;
                swingProgress = swinging ? (7 - swingLeft) / 6f : 0f;
                return;
            }
            if (swinging) {
                if (++swingInt >= 6) {
                    swingInt = 0;
                    swinging = false;
                }
            } else {
                swingInt = 0;
            }
            swingProgress = swingInt / 6f;
        }

        void fill(Sample s) {
            s.clear();
            s.x = x;
            s.y = y;
            s.z = z;
            s.prevX = prevX;
            s.prevY = prevY;
            s.prevZ = prevZ;
            s.yaw = yaw;
            s.pitch = pitch;
            s.swingProgress = swingProgress;
            s.swinging = swinging;
            s.sneak = sneak;
            s.sprint = sprint;
            s.using = using;
            s.blocking = using && held == 1;
            s.hurtTime = hurtTime;
            s.riding = riding;
            // diamond sword, bread, bow, wool, stick
            s.itemId = held == 1 ? 276 : held == 2 ? 297 : held == 3 ? 261 : held == 4 ? 35 : held == 5 ? 280 : 0;
            s.sword = held == 1;
            s.foodOrBow = held == 2 || held == 3;
            s.block = held == 4;
        }
    }

    /** A Puppet with its Track and settings; remembers the flags, the Scaffold kinds and the alerts (cooldown in ms). */
    static final class Drv {
        final Puppet pu = new Puppet();
        final Track t;
        final Params p = new Params();
        final Sample s = new Sample();
        final EnumSet<Check> flagged = EnumSet.noneOf(Check.class);
        final List<String> alerts = new ArrayList<String>();
        final long[] lastAlert = new long[Check.ALL.length];
        long cooldown = 5000;
        int towerAdds, flatAdds, curTick;
        double firstEagleAdd = -1;
        private final double[] before = new double[Check.ALL.length];

        Drv(String name) {
            t = new Track(UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)), name, 1, 0);
            p.listener = (tr, c) -> {
                double v = tr.vl(c);
                if (c == Check.SCAFFOLD) {
                    if (tr.scType == 1) towerAdds++;
                    else flatAdds++;
                }
                if (c == Check.EAGLE && firstEagleAdd < 0) firstEagleAdd = v - before[c.ordinal()];
                if (v < p.threshold) return;
                flagged.add(c);
                long now = curTick * 50L, last = lastAlert[c.ordinal()];
                if (last == 0 || now - last >= cooldown) {
                    lastAlert[c.ordinal()] = now;
                    alerts.add(curTick + " " + c.label + " VL " + String.format(Locale.ROOT, "%.1f", v));
                }
            };
        }

        /** One client tick (the packets of this tick already given to the Puppet). */
        void tick(int tick) {
            curTick = tick;
            System.arraycopy(t.vl, 0, before, 0, before.length);
            pu.fill(s);
            Checks.tick(t, s, p, tick, tick * 50L);
            pu.update();
        }

        String vls() {
            StringBuilder sb = new StringBuilder();
            for (Check c : Check.ALL) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(c.label).append('=').append(String.format(Locale.ROOT, "%.1f", t.vl(c)));
            }
            return sb.toString();
        }

        String codes() {
            return AcSelfTest.codes(flagged);
        }
    }

    private static double q32(double v) {
        return Math.round(v * 32) / 32.0;
    }

    /** An angle as a packet carries it (1/256 of a turn). */
    private static float qa(float a) {
        return Math.round(a * 256f / 360f) * 360f / 256f;
    }

    // ================================================================ Mellow cases (acsynth)

    /** A made-up player for the Mellow cases: a move packet every tick (position to 1/32, angles to 1/256 turn). */
    static final class M {
        final Drv d;
        int tick = 1000;
        double x, y = 100, z;
        float yaw, pitch;
        /** Vanilla jumping: vertical speed and the height of the ground. */
        double vy, groundY = 100;
        boolean jumping;

        M(String name) {
            d = new Drv(name);
            d.pu.spawn(x, y, z, yaw, pitch);
        }

        Puppet pu() {
            return d.pu;
        }

        void step(double dx, double dy, double dz) {
            x += dx;
            y += dy;
            z += dz;
            d.pu.move(q32(x), q32(y), q32(z), qa(yaw), qa(pitch));
            d.tick(tick++);
        }

        /** n ticks at bps blocks/s towards moveYaw (Minecraft yaw: 0 = +z, 90 = -x); vanilla jumps while jumping. */
        void walk(int n, double bps, float moveYaw) {
            for (int i = 0; i < n; i++) {
                double v = bps / 20.0, dy = 0;
                if (jumping) {
                    if (y <= groundY + 1e-9) vy = 0.42;
                    dy = vy;
                    vy = (vy - 0.08) * 0.98;
                    if (y + dy < groundY) dy = groundY - y;
                }
                step(-Math.sin(Math.toRadians(moveYaw)) * v, dy, Math.cos(Math.toRadians(moveYaw)) * v);
            }
        }

        double vl(Check c) {
            return d.t.vl(c);
        }
    }

    private static void expect(String name, M m, EnumSet<Check> want) {
        count(m.d.flagged.equals(want), "ac " + name + " flagged=" + m.d.codes() + " want=" + codes(want) + " | " + m.d.vls());
    }

    private static void count(boolean ok, String line) {
        if (ok) pass++;
        else fail++;
        LOG.info((ok ? "PASS " : "FAIL ") + line);
    }

    static String codes(EnumSet<Check> s) {
        StringBuilder sb = new StringBuilder();
        for (Check c : s) sb.append(sb.length() > 0 ? "," : "").append(c.code);
        return sb.toString();
    }

    private static final EnumSet<Check> NONE = EnumSet.noneOf(Check.class);
    private static final EnumSet<Check> NS = EnumSet.of(Check.NOSLOW), AB = EnumSet.of(Check.AUTOBLOCK),
            EG = EnumSet.of(Check.EAGLE), SC = EnumSet.of(Check.SCAFFOLD);

    public static void run() {
        pass = 0;
        fail = 0;
        // ---------------- NoSlow: +1 about every 300 ms (6 ticks) while sprinting with a slowing item
        M m = noSlow(1, 20, 4.3);
        count(m.vl(Check.NOSLOW) == 3 && m.d.flagged.isEmpty(), "ac NS sprint + sword block 1 s: VL 3, not flagged yet | " + m.d.vls());
        m = noSlow(1, 80, 5.6);
        expect("NS sprint + sword block 4 s", m, NS);
        count(m.vl(Check.NOSLOW) == 13, "ac NS sprint + sword block 4 s: VL 13 (ticks 5, 11 ... 77) | " + m.d.vls());
        expect("NS sprint + sword block 1 s x4 (0.5 s walking between)", noSlowBursts(4, 20, 10), NS);
        m = noSlow(2, 60, 5.6);
        count(m.vl(Check.NOSLOW) == 10 && m.d.flagged.equals(NS), "ac NS sprint while eating 3 s: VL 10 = flagged | " + m.d.vls());
        expect("NS sprint while drawing a bow 4 s", noSlow(3, 80, 5.6), NS);
        expect("NS not: sprint + sword block 150 ms bursts x40", noSlowBursts(40, 3, 3), NONE);
        expect("NS not: sword block walking (no sprint) 5 s", noSlowWalk(), NONE);
        expect("NS not: sprint + sword block while riding", noSlowRiding(), NONE);
        // ---------------- AutoBlock: two swing records within 1 s with the sword up 150 ms before and still up after
        expect("AB 2 block-hits within 1 s, blocking before and after", autoBlock(2, 10, 0), AB);
        m = autoBlock(1, 0, 0);
        count(m.d.flagged.equals(AB) && m.vl(Check.AUTOBLOCK) == 14,
                "ac AB one block-hit with the sword kept up: 2 swing records (a swing shows 5 ticks), VL 14 | " + m.d.vls());
        expect("AB not: swings without blocking 5 s", swingsNoBlock(), NONE);
        expect("AB not: block-hit, sword down on the hit and up again 4 ticks later (x10)", legitBlockHit(4), NONE);
        // the first swing record comes 2 ticks after the swing packet (swingProgress is still 0 the tick after)
        expect("AB not: sword raised on the hit tick (one hit)", autoBlock(1, 0, -1), NONE);
        expect("AB sword raised 100 ms before one hit (200 ms before the first swing record)", autoBlock(1, 0, 2), AB);
        // ---------------- Eagle
        m = eagle(2, 8, 0, 80f, 4, 3.0, 12);
        expect("EG 2-tick crouch taps, swing on release, looking down with a block, backwards", m, EG);
        count(Math.abs(m.d.firstEagleAdd - 5.796) < 0.01,
                "ac EG first add = 2 x 1.4 (swing on the release tick) x 1.8 (directly back) x 1.15 (1 in a row) = 5.796, got "
                        + String.format(Locale.ROOT, "%.3f", m.d.firstEagleAdd));
        expect("EG 1-tick taps, swing on the tick after release", eagle(1, 8, 1, 80f, 4, 3.0, 12), EG);
        expect("EG not: 3-tick crouches (ninja bridging), swing on release", eagle(3, 9, 0, 80f, 4, 3.0, 12), NONE);
        expect("EG not: 4-6 tick crouches, swing inside the crouch", eagleLong(), NONE);
        expect("EG not: quick taps looking at pitch 60", eagle(2, 8, 0, 60f, 4, 3.0, 12), NONE);
        expect("EG not: quick taps holding a sword", eagle(2, 8, 0, 80f, 1, 3.0, 12), NONE);
        expect("EG not: quick taps, swing 2 ticks after release", eagle(2, 8, 2, 80f, 4, 3.0, 12), NONE);
        // ---------------- Scaffold
        expect("SC backwards 6 b/s jumping, looking down, swinging with blocks", scaffold(6.0, 80f, 180f, true, 4, true), SC);
        m = tower();
        count(m.d.flagged.equals(SC) && m.d.towerAdds > 0, "ac SC tower jumping up while moving back 4.5 b/s: flagged, tower adds="
                + m.d.towerAdds + " horizontal adds=" + m.d.flatAdds + " | " + m.d.vls());
        expect("SC not: backwards 2.5 b/s jumping", scaffold(2.5, 80f, 180f, true, 4, true), NONE);
        expect("SC not: forwards 6 b/s jumping (looking where it goes)", scaffold(6.0, 80f, 0f, true, 4, true), NONE);
        expect("SC not: backwards 11 b/s jumping (over Mellow's 10 b/s limit)", scaffold(11.0, 80f, 180f, true, 4, true), NONE);
        expect("SC not: backwards 6 b/s jumping, no swing", scaffold(6.0, 80f, 180f, true, 4, false), NONE);
        expect("SC not: backwards 6 b/s jumping, pitch 45", scaffold(6.0, 45f, 180f, true, 4, true), NONE);
        expect("SC not: backwards 6 b/s jumping, holding a sword", scaffold(6.0, 80f, 180f, true, 1, true), NONE);
        expect("SC not: backwards 6 b/s on flat ground (no vertical movement: Mellow needs |accelY| >= 0.001)",
                scaffold(6.0, 80f, 180f, false, 4, true), NONE);
        // ---------------- nothing
        expect("plain sprint-jumping runner 10 s", runner(), NONE);
        LOG.info("ac synth done pass=" + pass + " fail=" + fail);

        // ---------------- report only: how the Mellow checks judge some legit play
        m = legitBlockHit(2);
        LOG.info("REPORT ac AB block-hit, sword down on the hit and up again 2 ticks later (x10): flagged=" + m.d.codes() + " | " + m.d.vls());
        m = eagle(2, 400, 0, 80f, 4, 3.0, 1);
        LOG.info("REPORT ac EG one 2-tick tap with a swing on release, then 20 s walking back without clicking: flagged="
                + m.d.codes() + " | " + m.d.vls());
        legacyReport();
    }

    /** item: 1 sword (blocking), 2 food, 3 bow; sprinting at bps for n ticks after 1 s standing. */
    static M noSlow(int item, int n, double bps) {
        M m = new M("ns");
        m.pu().held = item;
        m.walk(20, 0, 0);
        m.pu().using = true;
        m.pu().sprint = true;
        m.walk(n, bps, 0);
        return m;
    }

    static M noSlowBursts(int bursts, int on, int off) {
        M m = new M("nsb");
        m.pu().held = 1;
        m.walk(20, 0, 0);
        for (int b = 0; b < bursts; b++) {
            m.pu().using = true;
            m.pu().sprint = true;
            m.walk(on, 5.6, 0);
            m.pu().using = false;
            m.walk(off, 5.6, 0);
        }
        return m;
    }

    static M noSlowWalk() {
        M m = new M("nsw");
        m.pu().held = 1;
        m.pu().using = true;
        m.walk(100, 4.3, 0);
        return m;
    }

    static M noSlowRiding() {
        M m = new M("nsr");
        m.pu().held = 1;
        m.pu().using = true;
        m.pu().sprint = true;
        m.pu().riding = true;
        m.walk(100, 5.6, 0);
        return m;
    }

    /**
     * Standing with the sword up (blocking), hits block-hits, gap ticks apart. late > 0: the sword goes up only late
     * ticks before the first hit; late < 0: on the tick of the first hit.
     */
    static M autoBlock(int hits, int gap, int late) {
        M m = new M("ab");
        m.pu().held = 1;
        m.walk(20, 0, 0);
        m.pu().using = late == 0;
        m.walk(10 - Math.max(0, late), 0, 0);
        if (late > 0) {
            m.pu().using = true;
            m.walk(late, 0, 0);
        }
        for (int h = 0; h < hits; h++) {
            m.pu().using = true;
            m.pu().swing();
            m.walk(h == hits - 1 ? 40 : gap, 0, 0);
        }
        return m;
    }

    static M swingsNoBlock() {
        M m = new M("sw");
        m.pu().held = 1;
        m.pu().sprint = true;
        for (int i = 0; i < 100; i++) {
            if (i % 4 == 0) m.pu().swing();
            m.walk(1, 5.6, 0);
        }
        return m;
    }

    /** 1.8 block-hitting: blocking 10 ticks, the sword goes down on the hit and up again up ticks later; 10 times. */
    static M legitBlockHit(int up) {
        M m = new M("lb");
        m.pu().held = 1;
        m.walk(20, 0, 0);
        for (int h = 0; h < 10; h++) {
            m.pu().using = true;
            m.walk(10, 0, 0);
            m.pu().using = false;
            m.pu().swing();
            m.walk(up, 0, 0);
        }
        m.pu().using = true;
        m.walk(20, 0, 0);
        return m;
    }

    /**
     * Bridging straight backwards (looking at yaw 0, moving to 180) at bps holding item (4 = a block), pitch: n
     * crouch taps of len ticks, one every every ticks, with a swing swingAfter ticks after the release.
     */
    static M eagle(int len, int every, int swingAfter, float pitch, int item, double bps, int n) {
        M m = new M("eg");
        m.pu().held = item;
        m.pitch = pitch;
        m.walk(20, bps, 180f);
        for (int k = 0; k < n; k++) {
            m.pu().sneak = true;
            m.walk(len, bps * 0.3, 180f);
            m.pu().sneak = false;
            for (int i = 0; i < every - len; i++) {
                if (i == swingAfter) m.pu().swing();
                m.walk(1, bps, 180f);
            }
        }
        m.walk(20, bps, 180f);
        return m;
    }

    static M eagleLong() {
        M m = new M("egl");
        m.pu().held = 4;
        m.pitch = 80f;
        Random r = new Random(4);
        m.walk(20, 3.0, 180f);
        for (int k = 0; k < 30; k++) {
            int len = 4 + r.nextInt(3);
            m.pu().sneak = true;
            for (int i = 0; i < len; i++) {
                if (i == len / 2) m.pu().swing();
                m.walk(1, 1.0, 180f);
            }
            m.pu().sneak = false;
            m.walk(6, 3.0, 180f);
        }
        return m;
    }

    /** 5 s at bps towards moveYaw (looking at yaw 0), sprinting, jumping or not, a swing every 3 ticks or none. */
    static M scaffold(double bps, float pitch, float moveYaw, boolean jump, int item, boolean swing) {
        M m = new M("sc");
        m.pu().held = item;
        m.pitch = pitch;
        m.pu().sprint = true;
        // already at speed before the clicks start (the speed ramp after standing passes 5-10 b/s)
        m.walk(20, bps, moveYaw);
        m.jumping = jump;
        for (int i = 0; i < 100; i++) {
            if (swing && i % 3 == 0) m.pu().swing();
            m.walk(1, bps, moveYaw);
        }
        return m;
    }

    /** Jumping up one block at a time (vanilla jumps, landing one higher each time) while moving back at 4.5 b/s. */
    static M tower() {
        M m = new M("tw");
        m.pu().held = 4;
        m.pitch = 82f;
        m.walk(20, 0, 180f);
        m.jumping = true;
        for (int i = 0; i < 100; i++) {
            if (i % 3 == 0) m.pu().swing();
            if (m.vy < 0 && m.y >= m.groundY + 1) m.groundY += 1;
            m.walk(1, 4.5, 180f);
        }
        return m;
    }

    /** Sprint-jumping around a square (turning every 2 s), holding blocks, clicking now and then. */
    static M runner() {
        M m = new M("run");
        m.pu().sprint = true;
        m.pu().held = 4;
        m.jumping = true;
        m.pitch = 10f;
        for (int i = 0; i < 200; i++) {
            m.yaw = (i / 40) * 90f;
            if (i % 10 == 0) m.pu().swing();
            m.walk(1, 7.1, m.yaw);
        }
        return m;
    }

    // ================================================================ the old legit scenarios through the Mellow checks (report only)

    /** Calls of the old scenarios on their player: swings and hurts reach the Puppet; the Mellow checks use nothing else. */
    static final class Ev {
        final Sim s;

        Ev(Sim s) {
            this.s = s;
        }

        void swing(int tick) {
            s.d.pu.swing();
        }

        void hurt(int tick) {
            s.d.pu.hurt();
        }

        void teleport(int tick) {
        }

        void placedBelow(int tick, int bx, int by, int bz) {
        }

        void hitLanded(int tick, int victimKey, float bearing) {
        }

        void userHit(double dirX, double dirZ, boolean wall, boolean other, boolean burning, int extra) {
        }
    }

    /**
     * A made-up player of the old scenarios: moves, sends its position only on "update" ticks (to 1/32, as a move
     * packet), and is judged by the Mellow checks through a Puppet. The surroundings fields are not used any more.
     */
    static final class Sim {
        final Drv d = new Drv("Sim");
        final Ev t = new Ev(this);
        final Random r;
        int tick = 1000;
        double x, y = 100, z;
        float yaw;
        boolean sprint, sneak, using, support = true, supportNear = true, slippery, liquid, climb, web, ground = true, ceiling;
        byte held, count = 16;
        float mul = 1f;
        int updEvery = 1;
        boolean silent;
        float yawJitter = 8f;
        float pitch;
        boolean heldBlock;
        /** With updEvery > 1: sneak and clicks only show on the ticks with a packet (a 1x replay, an observer under 20 FPS). */
        boolean bunch;
        boolean seenSneak;
        int pendSwing;
        /** Like the vanilla server (EntityTrackerEntry): a player's moves go out every 2 ticks and on a metadata change (sneak). */
        boolean metaSend;

        Sim(long seed, int level, boolean ka) {
            r = new Random(seed);
            d.pu.spawn(x, y, z, 0, 0);
        }

        double jit(double v) {
            return v + (r.nextDouble() * 2 - 1) * 0.01;
        }

        /** One tick: moves by (dx, dy, dz); the checks run. */
        void step(double dx, double dy, double dz) {
            x += dx;
            y += dy;
            z += dz;
            boolean upd = !silent && (updEvery <= 1 || tick % updEvery == 0 || (bunch && metaSend && sneak != seenSneak));
            float lookYaw = yaw + (float) ((r.nextDouble() * 2 - 1) * yawJitter);
            if (upd) d.pu.move(q32(x), q32(y), q32(z), qa(lookYaw), qa(pitch));
            if (bunch && upd) {
                seenSneak = sneak;
                if (pendSwing > 0) d.pu.swing();
                pendSwing = 0;
            }
            d.pu.sneak = bunch ? seenSneak : sneak;
            d.pu.sprint = sprint;
            d.pu.using = using;
            d.pu.held = heldBlock ? 4 : held == 4 ? 5 : held;
            d.tick(tick);
            tick++;
        }

        void walk(double speed, float moveYaw, float headOff) {
            double v = jit(speed);
            yaw = moveYaw + headOff;
            step(-Math.sin(Math.toRadians(moveYaw)) * v, 0, Math.cos(Math.toRadians(moveYaw)) * v);
        }

        /** A click (swing) this tick; held back to the next packet tick when bunched. */
        void click() {
            if (bunch) pendSwing++;
            else d.pu.swing();
        }

        void idle(int n) {
            for (int i = 0; i < n; i++) step(0, 0, 0);
        }
    }

    private static int legacyRuns, legacyFlagged;

    private static void report(String name, Sim s) {
        legacyRuns++;
        if (!s.d.flagged.isEmpty()) legacyFlagged++;
        LOG.info("REPORT ac legacy " + name + " flagged=" + s.d.codes() + " | " + s.d.vls());
    }

    /** The old legit scenarios (made for the old checks), seeds 1-3: what the Mellow checks make of them. */
    static void legacyReport() {
        legacyRuns = 0;
        legacyFlagged = 0;
        for (long seed = 1; seed <= 3; seed++) {
            String sfx = " s" + seed;
            int level = 0;
            report("L1 sprint" + sfx, l1(seed, level));
            report("L2 bhop" + sfx, bhop(seed, level, 0.35, 1f));
            report("L3 speed2" + sfx, bhop(seed, level, 0.50, 1.4f));
            report("L4 ice" + sfx, l4(seed, level));
            report("L5 knockback" + sfx, l5(seed, level));
            report("L6 pearl" + sfx, l6(seed, level));
            report("L7 fireball" + sfx, l7(seed, level));
            report("L8 blockhit" + sfx, l8(seed, level));
            report("L8b blockhit half bunched" + sfx, l8(seed, level, 0.5));
            report("L8c blockhit moving knockback half bunched" + sfx, l8(seed, level, 0.5, 0.2));
            report("L9 animation" + sfx, l9(seed, level));
            report("L10 eat bow" + sfx, l10(seed, level));
            report("L11a backward bridge" + sfx, bridge(seed, level, 0.21, 1f, false, 180f));
            report("L11b speed2 bridge" + sfx, bridge(seed, level, 0.29, 1.4f, false, 180f));
            report("L11c telly" + sfx, l11telly(seed, level));
            report("L11d diagonal" + sfx, l11diag(seed, level));
            report("L11e sneak bridge" + sfx, bridge(seed, level, 0.06, 1f, false, 180f));
            report("L12 diagonal sprint" + sfx, l12(seed, level));
            report("L13 turns" + sfx, l13(seed, level));
            report("L13b turns 0.5x" + sfx, l13slow(seed, level));
            report("L14 ladder" + sfx, l14(seed, level));
            report("L15 lag" + sfx, l15(seed, level));
            report("L15b air lag" + sfx, l15air(seed, level));
            report("L16 jump boost" + sfx, l16(seed, level));
            report("L17 fall" + sfx, l17(seed, level));
            report("L18 velocity" + sfx, l18(seed, level));
            report("L19 multi hit" + sfx, l19(seed, level));
            report("L20 sprint god bridge" + sfx, bridge(seed, level, 0.281, 1f, true, 0f));
            report("L21 diagonal sprint bridge" + sfx, l21(seed, level));
            report("L22 head hitter" + sfx, l22(seed, level, 0.46, 1f));
            report("L22b head hitter speed2" + sfx, l22(seed, level, 0.64, 1.4f));
            report("L23 high ping victim" + sfx, l23(seed, level));
            report("L24 eat sprint flag kept" + sfx, l24(seed, level));
            report("L25 eat hit eat" + sfx, l25(seed, level, 0.3));
            report("L25b eat hit eat half bunched" + sfx, l25(seed, level, 0.5));
            report("L26 bow punch" + sfx, l26(seed, level, 0.3));
            report("L27 stale eat flag" + sfx, l27(seed, level));
            report("L28 fall while eating" + sfx, l28(seed, level));
            report("L29 stuck 1.9+ sword block" + sfx, l29(seed, level));
            report("L31 jump tower" + sfx, l31(seed, level, 10, 1f));
            report("L31b fast jump tower" + sfx, l31(seed, level, 8, 1f));
            report("L31c jump boost tower" + sfx, l31(seed, level, 5, 1.45f));
            report("L32 ninja bridge" + sfx, l32ninja(seed, level));
            report("L32c ninja bridge 2-tick packets" + sfx, l32bunched(seed, level, 0.5, 2));
            report("L32d ninja bridge 2-tick crouches 2-tick packets" + sfx, l32bunched(seed, level, 1.0, 2));
            report("L32e ninja bridge 3-tick packets" + sfx, l32bunched(seed, level, 0.5, 3));
            report("L32f ninja bridge vanilla tracker packets" + sfx, l32bunched(seed, level, 0.5, -2));
            report("L32g ninja bridge 1-2 tick crouches vanilla tracker packets" + sfx, l32bunched(seed, level, -1, -2));
            report("L33 fast shift tapper" + sfx, l33tapper(seed, level));
            report("L33b spam click shift tapper" + sfx, l33spam(seed, level));
            report("L34 breezily" + sfx, l34breezily(seed, level));
            report("L34b breezily vanilla tracker packets" + sfx, l34bunched(seed, level));
            report("L35 sneak fight holding blocks" + sfx, l35fight(seed, level));
            report("L36 sneak tower" + sfx, l36sneakTower(seed, level));
            report("L37 ninja re-press 3-5 ticks" + sfx, l37repress(seed, level, 1, false));
            report("L37b ninja re-press 2-tick packets" + sfx, l37repress(seed, level, 2, false));
            report("L37c ninja re-press vanilla tracker packets" + sfx, l37repress(seed, level, 2, true));
            report("L37d ninja re-press 3-tick packets" + sfx, l37repress(seed, level, 3, false));
            report("L38 shift tapper one double-tap emote" + sfx, l38emote(seed, level));
            report("L39 teabag holding blocks" + sfx, l39teabag(seed, level, false));
            report("L39b teabag vanilla tracker packets" + sfx, l39teabag(seed, level, true));
        }
        LOG.info("REPORT ac legacy done: " + legacyFlagged + " of " + legacyRuns + " old legit scenarios would be flagged by the Mellow checks");
    }

    // ================================================================ real recording (dev mode "acrec")

    /**
     * Plays a /fzac rec CSV (by column name: tick, name, x, y, z, yaw, pitch, updated, sprint, sneak, using, held,
     * swing, hurt) through a Puppet per player (as the vanilla client would have shown each one) and the real checks,
     * at 50 ms a tick. In the old files (with a "support" column) held 4 means "anything else", taken as a block.
     */
    public static void runRec(String path) {
        pass = 0;
        fail = 0;
        String wantSpec = System.getProperty("fzclient.acrecwant", "ddoozy:EG");
        String wantName = wantSpec.substring(0, wantSpec.indexOf(':'));
        String wantCode = wantSpec.substring(wantSpec.indexOf(':') + 1);
        List<String[]> rows = new ArrayList<String[]>();
        Map<String, Integer> col = new java.util.HashMap<String, Integer>();
        try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream(path), java.nio.charset.StandardCharsets.UTF_8))) {
            String[] head = in.readLine().trim().split(",");
            for (int i = 0; i < head.length; i++) col.put(head[i], i);
            String l;
            while ((l = in.readLine()) != null) if (!l.trim().isEmpty()) rows.add(l.trim().split(",", -1));
        } catch (Exception e) {
            LOG.info("FAIL acrec cannot read " + path + ": " + e);
            LOG.info("acrec done pass=0 fail=1");
            return;
        }
        boolean oldFile = col.containsKey("support");
        LOG.info("acrec file rows=" + rows.size() + " columns=" + col.keySet() + (oldFile ? " (old format: held 4 taken as a block)" : ""));
        Map<String, Drv> players = new LinkedHashMap<String, Drv>();
        int first = Integer.MAX_VALUE, last = Integer.MIN_VALUE;
        for (String[] r : rows) {
            String name = r[col.get("name")];
            int tick = Integer.parseInt(r[col.get("tick")]);
            first = Math.min(first, tick);
            last = Math.max(last, tick);
            double x = Double.parseDouble(r[col.get("x")]), y = Double.parseDouble(r[col.get("y")]), z = Double.parseDouble(r[col.get("z")]);
            float yaw = Float.parseFloat(r[col.get("yaw")]), pitch = Float.parseFloat(r[col.get("pitch")]);
            Drv d = players.get(name);
            if (d == null) {
                d = new Drv(name);
                d.pu.spawn(x, y, z, yaw, pitch);
                players.put(name, d);
            }
            Puppet pu = d.pu;
            if ("1".equals(r[col.get("updated")])) pu.move(x, y, z, yaw, pitch);
            if ("1".equals(r[col.get("swing")])) pu.swing();
            if ("1".equals(r[col.get("hurt")])) pu.hurt();
            pu.sprint = "1".equals(r[col.get("sprint")]);
            pu.sneak = "1".equals(r[col.get("sneak")]);
            pu.using = "1".equals(r[col.get("using")]);
            pu.held = Integer.parseInt(r[col.get("held")]);
            d.tick(tick);
        }
        LOG.info("acrec ticks " + first + ".." + last + " (" + (last - first + 1) + " ticks, " + players.size() + " players)");
        for (Map.Entry<String, Drv> e : players.entrySet()) {
            Drv d = e.getValue();
            LOG.info("acrec VL " + e.getKey() + " | " + d.vls() + " | flagged=" + d.codes() + " | Scaffold adds tower=" + d.towerAdds
                    + " horizontal=" + d.flatAdds + " | alerts=" + d.alerts.size() + (d.alerts.isEmpty() ? "" : " " + d.alerts));
        }
        Drv want = players.get(wantName);
        boolean ok = want != null && want.flagged.contains(byCode(wantCode));
        count(ok, "acrec " + wantName + " flagged=" + (want == null ? "(not in the file)" : want.codes()) + " want contains " + wantCode);
        LOG.info("acrec done pass=" + pass + " fail=" + fail);
    }

    private static Check byCode(String code) {
        for (Check c : Check.ALL) if (c.code.equals(code)) return c;
        return Check.EAGLE;
    }

    // ================================================================ the old legit scenarios (report only)

    /** Bridging backwards at sneak-walk / walk speed, looking down, holding blocks. */
    static Sim blockSim(long seed, int level) {
        Sim s = new Sim(seed, level, true);
        s.held = 4;
        s.heldBlock = true;
        s.count = 64;
        s.pitch = 79f;
        s.idle(60);
        return s;
    }

    /** One crouch of len ticks (sneak on from the first tick, off on the tick after the last), walking meanwhile. */
    static void crouch(Sim s, int len, double speed, int swingAt) {
        int start = s.tick;
        for (int i = 0; i < len; i++) {
            s.sneak = true;
            if (s.tick == start + swingAt) s.t.swing(s.tick);
            s.pitch = 78f + (float) (s.r.nextGaussian() * 1.5);
            s.walk(speed * 0.3, 180, 180);
        }
        s.sneak = false;
    }

    /** Ninja bridging: sneak 3-6 ticks at each edge and place while crouched (sometimes a second click), human jitter. */
    static Sim l32ninja(long seed, int level) {
        Sim s = blockSim(seed, level);
        int col = (int) Math.floor(s.z);
        for (int b = 0; b < 140; b++) {
            int len = s.r.nextDouble() < 0.1 ? 2 : 3 + s.r.nextInt(4);
            int sw = 1 + s.r.nextInt(Math.max(1, len - 1));
            crouch(s, len, 0.13, sw);
            if (s.r.nextDouble() < 0.2) s.t.swing(s.tick);   // a second click right at the release
            s.t.placedBelow(s.tick, 0, 99, --col);
            int walk = 5 + s.r.nextInt(6);
            for (int i = 0; i < walk; i++) s.walk(0.13, 180, 180);
        }
        return s;
    }

    /** A fast shift-tapper: 2-tick taps mixed with 3-5 tick holds, the click inside the crouch half the time. */
    static Sim l33tapper(long seed, int level) {
        Sim s = blockSim(seed, level);
        for (int b = 0; b < 160; b++) {
            int len = s.r.nextDouble() < 0.35 ? 2 : 3 + s.r.nextInt(3);
            boolean inside = s.r.nextBoolean();
            crouch(s, len, 0.16, inside ? 1 + s.r.nextInt(len - 1) : -1);
            int after = inside ? -1 : s.r.nextInt(3);
            int walk = 4 + s.r.nextInt(5);
            for (int i = 0; i < walk; i++) {
                if (i == after) s.t.swing(s.tick);
                s.walk(0.16, 180, 180);
            }
        }
        return s;
    }

    /** Spam-clicking (12 a second) while shift-tapping for 1-4 ticks: a swing lands on most releases by chance. */
    static Sim l33spam(long seed, int level) {
        Sim s = blockSim(seed, level);
        for (int b = 0; b < 160; b++) {
            int len = 1 + s.r.nextInt(4);
            for (int i = 0; i < len; i++) {
                s.sneak = true;
                if (s.r.nextDouble() < 0.6) s.t.swing(s.tick);
                s.walk(0.05, 180, 180);
            }
            s.sneak = false;
            int walk = 5 + s.r.nextInt(5);
            for (int i = 0; i < walk; i++) {
                if (s.r.nextDouble() < 0.6) s.t.swing(s.tick);
                s.walk(0.16, 180, 180);
            }
        }
        return s;
    }

    /** Breezily bridging: diagonal, no sneaking at all, a click every few ticks. */
    static Sim l34breezily(long seed, int level) {
        Sim s = blockSim(seed, level);
        for (int i = 0; i < 1400; i++) {
            if (i % 4 == 0 || s.r.nextDouble() < 0.1) s.t.swing(s.tick);
            s.pitch = 77f + (float) (s.r.nextGaussian());
            s.walk(0.2, 225, 180);
            if (i % 5 == 0) s.t.placedBelow(s.tick, (int) Math.floor(s.x), 99, (int) Math.floor(s.z));
        }
        return s;
    }

    /** Fighting while holding blocks: crouch spam (1-3 ticks) and clicks, looking around (mostly not down). */
    static Sim l35fight(long seed, int level) {
        Sim s = blockSim(seed, level);
        float dir = 0;
        for (int i = 0; i < 1400; i++) {
            dir += (float) (s.r.nextGaussian() * 6);
            if (i % 40 == 0) s.pitch = s.r.nextDouble() < 0.2 ? 70f : (float) (s.r.nextGaussian() * 15 + 5);
            s.sneak = s.r.nextDouble() < (s.sneak ? 0.5 : 0.15);
            if (s.r.nextDouble() < 0.3) s.t.swing(s.tick);
            s.walk(s.sneak ? 0.065 : 0.2, dir, 0);
        }
        s.sneak = false;
        return s;
    }

    /** Jump-towering while holding sneak (10 ticks a block), then standing up and walking a bit. */
    static Sim l36sneakTower(long seed, int level) {
        Sim s = blockSim(seed, level);
        s.pitch = 88f;
        int by = 99;
        for (int k = 0; k < 6; k++) {
            s.sneak = true;
            for (int b = 0; b < 8; b++) {
                for (int ph = 0; ph < 10; ph++) {
                    double yOff = 1.25 * Math.sin(Math.PI * ph / 10.0);
                    s.y = by + 1 + yOff;
                    s.support = ph == 0;
                    s.ground = ph == 0;
                    if (ph == 4) {
                        s.t.swing(s.tick);
                        s.t.placedBelow(s.tick, 0, ++by, 0);
                    }
                    s.step(0, 0, 0);
                }
            }
            s.y = by + 1;
            s.support = s.ground = true;
            s.sneak = false;
            for (int i = 0; i < 30; i++) s.walk(0.2, 0, 180);
        }
        return s;
    }

    /**
     * Ninja bridging where the player often lets go and crouches again 3-5 ticks later (a re-press, never 1-2), placing
     * while crouched. every > 1: seen through packets every that many ticks (sneak and clicks bunched onto them; meta:
     * plus one on each sneak change, like the vanilla tracker).
     */
    static Sim l37repress(long seed, int level, int every, boolean meta) {
        Sim s = blockSim(seed, level);
        if (every > 1) {
            s.updEvery = every;
            s.bunch = true;
            s.metaSend = meta;
        }
        for (int b = 0; b < 140; b++) {
            int len = 3 + s.r.nextInt(4), at = len - 1 - s.r.nextInt(2);
            for (int i = 0; i < len; i++) {
                s.sneak = true;
                if (i == at) s.click();
                s.pitch = 79f + (float) s.r.nextGaussian();
                s.walk(0.04, 180, 180);
            }
            s.sneak = false;
            if (s.r.nextDouble() < 0.4) {
                int gap = 3 + s.r.nextInt(3);
                for (int i = 0; i < gap; i++) s.walk(0.06, 180, 180);
                int len2 = 3 + s.r.nextInt(3);
                for (int i = 0; i < len2; i++) {
                    s.sneak = true;
                    if (i == len2 - 2) s.click();
                    s.walk(0.04, 180, 180);
                }
                s.sneak = false;
            }
            int walk = 6 + s.r.nextInt(5);
            for (int i = 0; i < walk; i++) s.walk(0.13, 180, 180);
        }
        return s;
    }

    /** The fast shift-tapper (L33) who double-taps sneak once mid-bridge (an emote): one double shift with clicks around it. */
    static Sim l38emote(long seed, int level) {
        Sim s = blockSim(seed, level);
        for (int b = 0; b < 160; b++) {
            if (b == 80) {
                crouch(s, 2, 0.16, -1);
                s.t.swing(s.tick);
                s.walk(0.16, 180, 180);
                crouch(s, 2, 0.16, -1);
                s.t.swing(s.tick);
                for (int i = 0; i < 8; i++) s.walk(0.16, 180, 180);
            }
            int len = s.r.nextDouble() < 0.35 ? 2 : 3 + s.r.nextInt(3);
            boolean inside = s.r.nextBoolean();
            crouch(s, len, 0.16, inside ? 1 + s.r.nextInt(len - 1) : -1);
            int after = inside ? -1 : s.r.nextInt(3);
            int walk = 4 + s.r.nextInt(5);
            for (int i = 0; i < walk; i++) {
                if (i == after) s.t.swing(s.tick);
                s.walk(0.16, 180, 180);
            }
        }
        return s;
    }

    /** Teabagging over someone: holding blocks, looking down, sneak toggled every 1-3 ticks for 2-3 s, no clicks. */
    static Sim l39teabag(long seed, int level, boolean bunched) {
        Sim s = blockSim(seed, level);
        if (bunched) {
            s.updEvery = 2;
            s.bunch = true;
            s.metaSend = true;
        }
        s.pitch = 80f;
        for (int k = 0; k < 8; k++) {
            int n = 40 + s.r.nextInt(20);
            for (int i = 0; i < n; ) {
                int on = 1 + s.r.nextInt(3), off = 1 + s.r.nextInt(2);
                s.sneak = true;
                for (int j = 0; j < on; j++, i++) s.walk(0.01, 0, 0);
                s.sneak = false;
                for (int j = 0; j < off; j++, i++) s.walk(0.01, 0, 0);
            }
            for (int i = 0; i < 60; i++) s.walk(0.2, 90, 0);
        }
        return s;
    }

    /** Breezily (L34) seen through 2-tick packets plus one on each sneak change, clicks bunched. */
    static Sim l34bunched(long seed, int level) {
        Sim s = blockSim(seed, level);
        s.updEvery = 2;
        s.bunch = true;
        s.metaSend = true;
        for (int i = 0; i < 1400; i++) {
            if (i % 4 == 0 || s.r.nextDouble() < 0.1) s.click();
            s.pitch = 77f + (float) (s.r.nextGaussian());
            s.walk(0.2, 225, 180);
        }
        return s;
    }

    /**
     * Ninja bridging seen through packets every |every| ticks (a 1x replay, an observer under 20 FPS; every < 0:
     * also one on each sneak change, like the vanilla tracker): 2-3 tick crouches (share2 of them 2 ticks; share2 < 0:
     * 1-2 ticks), the place always on the last crouch tick; that click arrives bunched with the release and must not
     * look like a tap.
     */
    static Sim l32bunched(long seed, int level, double share2, int every) {
        Sim s = blockSim(seed, level);
        s.updEvery = Math.abs(every);
        s.bunch = true;
        s.metaSend = every < 0;
        for (int b = 0; b < 140; b++) {
            int len = share2 < 0 ? 1 + s.r.nextInt(2) : s.r.nextDouble() < share2 ? 2 : 3;
            for (int i = 0; i < len; i++) {
                s.sneak = true;
                if (i == len - 1) s.click();
                s.pitch = 79f + (float) (s.r.nextGaussian());
                s.walk(0.04, 180, 180);
            }
            s.sneak = false;
            int walk = 6 + s.r.nextInt(5);
            for (int i = 0; i < walk; i++) s.walk(0.13, 180, 180);
        }
        return s;
    }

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
}
