package dev.fzkc.fzhud.anticheat;

/**
 * The checks themselves (original code, made for this client). Each one only adds a "violation" after clear
 * evidence, violations fade with time, and a player is flagged only after several violations. Everything that
 * makes movement unpredictable (knockback, pushes, explosions, teleports, pearls, lag, ice, water, ladders, webs,
 * riding, effects) switches the movement checks off for a while.
 *
 * Numbers are blocks per tick (20 ticks = 1 s). Legit 1.8 maximums: walking 0.216, sprinting 0.281, sprint-jumping
 * about 0.33-0.36 on average, using an item (blocking, eating, drawing a bow) about 0.043 (input x0.2, no sprint),
 * Speed II x1.4.
 */
public final class Checks {
    private Checks() {}

    /** Angle in [-180, 180). */
    static float wrap(float a) {
        a %= 360f;
        if (a >= 180f) a -= 360f;
        if (a < -180f) a += 360f;
        return a;
    }

    /** One tick of one player: feeds the sample and runs every check. */
    public static void tick(Track t, Sample in, Params p) {
        t.feed(in);
        t.params = p;
        Sample s = t.at(0);
        for (Check c : Check.ALL) {
            int i = c.ordinal();
            if (c.decay > 0 && t.vl[i] > 0f) t.vl[i] = Math.max(0f, t.vl[i] - 1f / c.decay);
        }
        if (!p.judge) {
            // lag: forget everything half-done, judge nothing
            t.hitWaitN = 0;
            t.placeN = 0;
            t.runCount = 0;
            t.osMask = 0;
            t.velOpen = false;
            t.flyRun = 0;
            t.nsSpans = 0;
            t.useStart = Track.NEVER;
            t.wasUsing = s.using;
            return;
        }
        autoBlock(t, s, p);
        killAura(t, s, p);
        noSlow(t, s, p);
        scaffold(t, s, p);
        omniSprint(t, s, p);
        if (t.velOpen && s.tick - t.velStart >= 20 + t.velExtra) {
            velocityFinish(t);
            t.velOpen = false;
        }
        speed(t, s, p);
        fly(t, s, p);
    }

    // ---------------------------------------------------------------- shared

    static void violation(Track t, Check c, Params p, String template, Object... args) {
        int i = c.ordinal();
        t.vl[i] += 1f;
        t.evText[i] = template;
        t.evArgs[i] = args;
        // "need" violations, the older ones still at least half there (AutoBlock: 2 within 30 s, Speed: 3 within 10 s)
        if (!t.flagged[i] && t.vl[i] >= p.need(c) - 0.5f) {
            t.flagged[i] = true;
            if (p.listener != null) p.listener.flag(t, c);
        }
    }

    /**
     * Nothing in [since, now] (and some time before) that makes movement unpredictable: hurt or pushed (hurtWin
     * ticks before), teleport / pearl / lag / riding (40 before), ice or slime (40 before), water, lava, ladder or
     * web (10 before), and the player is past the warm-up.
     */
    static boolean cleanSince(Track t, int since, int hurtWin) {
        if (t.size == 0) return false;
        int now = t.at(0).tick;
        if (since - t.firstTick < 40 || now - t.firstTick < 40) return false;
        if (t.lastHurt >= since - hurtWin) return false;
        if (t.lastTeleport >= since - 40 || t.lastLag >= since - 40 || t.lastRide >= since - 40) return false;
        if (t.lastSlippery >= since - 40) return false;
        return t.lastEnv < since - 10;
    }

    /** The last n ticks are all kept, clean, and at least a third of them had a move packet. */
    static boolean clean(Track t, int n, int hurtWin) {
        if (t.size <= n) return false;
        int now = t.at(0).tick;
        if (t.at(n).tick != now - n) return false;
        if (!cleanSince(t, now - n, hurtWin)) return false;
        int upd = 0;
        for (int i = 0; i < n; i++) if (t.at(i).updated) upd++;
        return upd * 3 >= n;
    }

    /** Average horizontal speed over the last n ticks. */
    static double hspeed(Track t, int n) {
        Sample a = t.at(0), b = t.at(n);
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz) / n;
    }

    /** Sprinting on the ground while moving backwards (110 degrees or more away from where the head looks). */
    static boolean backSprint(Track t) {
        if (t.size <= 4) return false;
        Sample s = t.at(0), b = t.at(4);
        if (!s.sprint || !s.pktGround || b.tick != s.tick - 4) return false;
        for (int i = 0; i < 3; i++) if (!t.at(i).support) return false;
        double dx = s.x - b.x, dz = s.z - b.z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d / 4 < 0.18) return false;
        float moveYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return Math.abs(wrap(moveYaw - s.yaw)) >= 110f;
    }

    static String one(double v) {
        return String.valueOf(Math.round(v * 10) / 10.0);
    }

    // ---------------------------------------------------------------- AutoBlock

    /**
     * A legit 1.8 client cannot attack while using an item (the attack presses are dropped while the sword is up),
     * so a legit block-hit drops the "using" flag around each hit. A hit is "blocked" when the player held a sword
     * and the flag stayed on in every tick from 3 before to 2 after the hit (a drop seen in a metadata packet counts
     * even when it was back on by the end of the tick). The server can still merge a short legit drop into one
     * tick, so 11 of the last 12 hits (10 on normal) within 15 s = one violation. Hits where the player moved
     * faster than blocking allows while "using" are skipped: a 1.9+ client on Hypixel can look blocked without
     * really blocking (it sprints and never sends a release).
     */
    static void autoBlock(Track t, Sample s, Params p) {
        int now = s.tick, w = 0;
        for (int i = 0; i < t.hitWaitN; i++) {
            int ht = t.hitWait[i];
            if (now - ht < 3) {
                t.hitWait[w++] = ht;
                continue;
            }
            if (!p.on(Check.AUTOBLOCK) || ht - t.firstTick < 40 || now - t.lastLag < 20 || ht < t.abCool) continue;
            Sample at = t.atTick(ht);
            if (at == null) continue;
            boolean blocked = at.held == 1, complete = true;
            int upd = 0;
            for (int k = ht - 3; k <= ht + 2; k++) {
                Sample q = t.atTick(k);
                if (q == null) { complete = false; break; }
                if (!q.using) blocked = false;
                if (q.updated) upd++;
            }
            if (!complete || upd == 0) continue;
            if (blocked) {
                Sample b10 = t.atTick(ht - 10);
                if (b10 == null) continue;
                double dx = at.x - b10.x, dz = at.z - b10.z;
                if (Math.sqrt(dx * dx + dz * dz) / 10 > 0.15) continue;
            }
            t.abTick[t.abHead] = ht;
            t.abBlocked[t.abHead] = blocked;
            t.abHead = (t.abHead + 1) % t.abTick.length;
            if (t.abN < t.abTick.length) t.abN++;
            int total = 0, b = 0;
            for (int k = 0; k < t.abN; k++) {
                int idx = (t.abHead - 1 - k + t.abTick.length) % t.abTick.length;
                if (now - t.abTick[idx] > 300) continue;
                total++;
                if (t.abBlocked[idx]) b++;
            }
            if (b >= (p.level == 1 ? 10 : 11)) {
                violation(t, Check.AUTOBLOCK, p, "ガードしたまま{0}回中{1}回攻撃", total, b);
                t.abN = 0;
                t.abCool = now + 100;   // one violation per fight: the next one needs a new 5 s later
            }
        }
        t.hitWaitN = w;
    }

    // ---------------------------------------------------------------- KillAura (experimental)

    /** Two different players hit within one tick in directions 100+ degrees apart, 3 times in 30 s. */
    static void killAura(Track t, Sample s, Params p) {
        if (!p.on(Check.KILLAURA) || t.kaEventN == 0 || s.tick - t.firstTick < 40) return;
        int n = Math.min(t.kaEventN, t.kaEvents.length), c = 0;
        for (int i = 0; i < n; i++) if (s.tick - t.kaEvents[i] <= 600) c++;
        if (c >= 3) {
            violation(t, Check.KILLAURA, p, "別方向の2人を同時に攻撃");
            t.kaEventN = 0;
        }
    }

    // ---------------------------------------------------------------- NoSlow

    /**
     * From 10 ticks after an item use starts (sprint momentum is gone by then), every 6 ticks: on the ground, no
     * jump, and faster than 0.17 b/t (four times the legit 0.043; with Speed II the legit speed is 0.06). Three
     * such spans in a row in one use = one violation (so a use of 22+ ticks: a full eat or a held bow). Swords are
     * not judged (see autoBlock: 1.9+ clients).
     */
    static void noSlow(Track t, Sample s, Params p) {
        int now = s.tick;
        if (s.using && !t.wasUsing) {
            t.useStart = now;
            t.nsSpans = 0;
            t.nsDone = false;
            t.nsSpeed = 0f;
        }
        t.wasUsing = s.using;
        if (!s.using || t.useStart == Track.NEVER || t.nsDone || !p.on(Check.NOSLOW)) return;
        int age = now - t.useStart;
        if (age < 10 || (age - 10) % 6 != 0) return;
        // food / potion / bow only: a 1.9+ client on Hypixel can look like it blocks with a sword while it does not
        boolean ok = (s.held == 2 || s.held == 3) && clean(t, 6, 30);
        double hs = 0;
        if (ok) {
            double minY = s.y, maxY = s.y;
            for (int i = 0; i < 6; i++) {
                Sample q = t.at(i);
                if (!q.support || !q.using) ok = false;
                minY = Math.min(minY, q.y);
                maxY = Math.max(maxY, q.y);
            }
            if (maxY - minY > 0.6) ok = false;
            hs = hspeed(t, 6);
        }
        double thr = 0.17 * Math.max(1.0, s.speedMul / 1.4);
        if (ok && hs >= thr) {
            t.nsSpans++;
            t.nsSpeed = (float) Math.max(t.nsSpeed, hs);
            if (t.nsSpans >= 3) {
                violation(t, Check.NOSLOW, p, s.held == 2 ? "食事中に {0} ブロック/秒で移動" : "弓を引きながら {0} ブロック/秒で移動",
                        one(t.nsSpeed * 20));
                t.nsDone = true;
            }
        } else {
            t.nsSpans = 0;
        }
    }

    // ---------------------------------------------------------------- Scaffold

    /**
     * Runs of blocks placed right under this player at one height (each within 12 ticks of the last). At 10
     * blocks, then every 5: (a) no jumping and moving at 0.31 b/t x effects or faster - legit sprint (god / speed)
     * bridging is at most 0.281; (b) from 15 blocks, no jumping and 10+ blocks a second x effects - legit diagonal
     * sprint bridging is about 8 (up to 9 over a short stretch); (c) 70% of the ticks sprinting backwards on the ground. Effects = the most seen during the run.
     * One violation per run.
     */
    static void scaffold(Track t, Sample s, Params p) {
        int now = s.tick;
        if (t.runCount > 0 && now - t.runLastTick > 12) t.runCount = 0;
        if (t.runCount > 0) {
            t.runTicks++;
            t.runMinPY = Math.min(t.runMinPY, s.y);
            t.runMaxPY = Math.max(t.runMaxPY, s.y);
            t.runMaxMul = Math.max(t.runMaxMul, s.speedMul);
            if (backSprint(t)) t.runBack++;
        }
        for (int i = 0; i < t.placeN; i++) {
            int y = t.placeY[i];
            if (t.runCount == 0 || y != t.runY) {
                t.runCount = 1;
                t.runY = y;
                t.runFirstTick = t.runLastTick = now;
                t.runStartX = s.x;
                t.runStartZ = s.z;
                t.runMinPY = t.runMaxPY = s.y;
                t.runTicks = 0;
                t.runBack = 0;
                t.runMaxMul = s.speedMul;
                t.runDone = false;
                continue;
            }
            t.runCount++;
            t.runLastTick = now;
            if (t.runCount < 10 || (t.runCount - 10) % 5 != 0 || t.runDone) continue;
            if (!p.on(Check.SCAFFOLD) || p.special || !cleanSince(t, t.runFirstTick, 30)) continue;
            int dur = Math.max(1, now - t.runFirstTick);
            double yr = t.runMaxPY - t.runMinPY, m = Math.max(t.runMaxMul, s.speedMul);
            double dx = s.x - t.runStartX, dz = s.z - t.runStartZ;
            double sp = Math.sqrt(dx * dx + dz * dz) / dur;
            double rate = (t.runCount - 1) * 20.0 / dur;
            boolean a = yr <= 0.25 && sp >= 0.31 * m;
            boolean b = yr <= 0.25 && t.runCount >= 15 && rate >= 10.0 * m;
            boolean c = t.runTicks >= 20 && yr <= 0.6 && t.runBack >= 0.7 * t.runTicks;
            if (a) {
                violation(t, Check.SCAFFOLD, p, "足元に{0}個置きながら {1} ブロック/秒で移動", t.runCount, one(sp * 20));
                t.runDone = true;
            } else if (b) {
                violation(t, Check.SCAFFOLD, p, "足元に毎秒{0}個設置", one(rate));
                t.runDone = true;
            } else if (c) {
                violation(t, Check.SCAFFOLD, p, "後ろ向きにダッシュしながら足元に設置");
                t.runDone = true;
            }
        }
        t.placeN = 0;
    }

    // ---------------------------------------------------------------- OmniSprint

    /**
     * Sprinting needs the forward key, so a legit player cannot sprint backwards or sideways (W+A / W+D is 45
     * degrees at most; a 180 turn leaves about 3 ticks of momentum on the ground). 16 backward-sprinting ticks on
     * the ground within 2 s = one violation. Not counted while blocks are being placed under the player (that is
     * Scaffold's (c), one alert for one behaviour) or in modes with abilities.
     */
    static void omniSprint(Track t, Sample s, Params p) {
        boolean bridging = t.runCount >= 2 && s.tick - t.runLastTick <= 12;
        boolean q = p.on(Check.OMNISPRINT) && !p.special && !bridging && backSprint(t) && clean(t, 4, 20);
        t.osMask = ((t.osMask << 1) | (q ? 1L : 0L)) & ((1L << 40) - 1);
        if (Long.bitCount(t.osMask) >= 16) {
            violation(t, Check.OMNISPRINT, p, "後ろ向きにダッシュ");
            t.osMask = 0;
        }
    }

    // ---------------------------------------------------------------- Velocity

    /**
     * Judges the user's hit on this player (opened by Track.userHit when the hurt arrived) over 20 ticks + the
     * victim's ping: "away" is the most the victim moved away from the user at any point after its closest point
     * (so running at the user and getting knocked back still counts as moving away). Legit knockback is always at
     * least ~0.2 block away, even with a jump reset; under 0.1 = suspicious (rising alone does not help: the common
     * cheat keeps the vertical part). Needs 4+ move packets (a lagging victim sends none) and no wall, water,
     * ladder, web, riding, teleport or lag. 6 suspicious of the last 8 judged hits (5 of 7 on normal) = flagged.
     */
    static void velocityFinish(Track t) {
        Params p = t.params;
        if (p == null || !p.on(Check.VELOCITY) || p.special || t.size == 0 || t.velBadEnv) return;
        int now = t.at(0).tick, start = t.velStart;
        if (start - t.firstTick < 40) return;
        if (t.lastTeleport >= start - 2 || t.lastLag >= start - 2 || t.lastRide >= start - 2 || t.lastEnv >= start - 2) return;
        double minProj = 0, away = 0;
        int upd = 0;
        for (int k = start + 1; k <= now; k++) {
            Sample q = t.atTick(k);
            if (q == null) return;
            double proj = (q.x - t.velX) * t.velDirX + (q.z - t.velZ) * t.velDirZ;
            away = Math.max(away, proj - minProj);
            minProj = Math.min(minProj, proj);
            if (q.updated) upd++;
        }
        if (upd < 4) return;
        boolean susp = away < 0.10;
        t.velRes[t.velHead] = susp;
        t.velHead = (t.velHead + 1) & 7;
        if (t.velN < 8) t.velN++;
        int window = p.level == 1 ? 7 : 8, need = p.level == 1 ? 5 : 6;
        int n = Math.min(t.velN, window), c = 0;
        for (int k = 0; k < n; k++) if (t.velRes[(t.velHead - 1 - k) & 7]) c++;
        if (n >= need && c >= need) {
            violation(t, Check.VELOCITY, p, "{0}回殴って{1}回ノックバックなし", n, c);
            t.velN = 0;
        }
    }

    // ---------------------------------------------------------------- Speed

    /**
     * Every 20 ticks: the average horizontal speed over those 20 ticks above 0.36 x effects + 0.22 (0.58 b/t =
     * 11.6 blocks/s without effects; + 0.12 on normal). Knockback, explosions and pushes (40 ticks), pearls,
     * teleports, lag, ice, slime and a block over the head (sprint-jumping under it is faster) switch it off.
     */
    static void speed(Track t, Sample s, Params p) {
        if (!p.on(Check.SPEED) || p.special || (s.tick - t.firstTick) % 20 != 0 || !clean(t, 20, 40)) return;
        if (t.lastCeil >= s.tick - 60) return;
        double m = 1;
        for (int i = 0; i <= 20; i++) m = Math.max(m, t.at(i).speedMul);
        double hs = hspeed(t, 20);
        if (hs > 0.36 * m + (p.level == 1 ? 0.12 : 0.22)) {
            violation(t, Check.SPEED, p, "{0} ブロック/秒で移動", one(hs * 20));
        }
    }

    // ---------------------------------------------------------------- Fly

    /**
     * Nothing solid within 1 block under any corner, no water / ladder / web / riding / entity under it, not hurt
     * for 2 s, and still within 0.5 blocks of height for 30 ticks with at least 10 move packets (a lagging player
     * is frozen in the air but sends nothing). A jump lasts 12 ticks, Jump V and fireball arcs rise and fall more.
     */
    static void fly(Track t, Sample s, Params p) {
        int now = s.tick;
        boolean c = p.on(Check.FLY) && !p.special && !s.supportNear && s.loaded && !s.liquid && !s.climb && !s.web
                && !s.riding && !s.entityBelow && now - t.lastHurt > 40 && now - t.firstTick >= 40
                && now - t.lastTeleport >= 40 && now - t.lastLag >= 40 && now - t.lastRide >= 40 && now - t.lastEnv > 10;
        if (!c) {
            t.flyRun = 0;
            return;
        }
        if (t.flyRun == 0) {
            t.flyMinY = t.flyMaxY = s.y;
            t.flyUpd = 0;
        }
        t.flyRun++;
        if (s.updated) t.flyUpd++;
        t.flyMinY = Math.min(t.flyMinY, s.y);
        t.flyMaxY = Math.max(t.flyMaxY, s.y);
        if (t.flyRun >= 30) {
            if (t.flyMaxY - t.flyMinY < 0.5 && t.flyUpd >= 10) {
                violation(t, Check.FLY, p, "足場なしで {0} 秒浮いている", one(t.flyRun / 20.0));
            }
            t.flyRun = 0;
        }
    }
}
