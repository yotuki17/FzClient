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
            t.towerCount = 0;
            t.osMask = 0;
            t.velOpen = false;
            t.flyRun = 0;
            t.nsSpans = 0;
            t.ehPend = 0;
            t.nsbSpans = 0;
            t.useStart = Track.NEVER;
            t.wasUsing = s.using;
            t.resetEagle();
            return;
        }
        swordUse(t, s);
        autoBlock(t, s, p);
        eatRunEnd(t, s, p);
        killAura(t, s, p);
        noSlow(t, s, p);
        scaffold(t, s, p);
        eagle(t, s, p);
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

    /** Highest share of the needed violations of any check (for sorting the /fzac debug list). */
    static float score(Track t, Params p) {
        float m = 0;
        for (Check c : Check.ALL) m = Math.max(m, t.flagged[c.ordinal()] ? 9f : t.vl[c.ordinal()] / p.need(c));
        return m;
    }

    /**
     * One short line for /fzac debug: each check's violations / needed ("AB 0.6/2", "!" = flagged) and the
     * evidence being gathered right now (blocked hits, hits while eating, Omni Sprint ticks, NoSlow spans,
     * blocks in the current run, Eagle taps / needed (5 with shift skip) and double shifts).
     */
    static String progress(Track t, Params p) {
        StringBuilder sb = new StringBuilder();
        for (Check c : Check.ALL) {
            int i = c.ordinal();
            if (t.vl[i] < 0.01f && !t.flagged[i]) continue;
            sb.append(' ').append(c.colour).append(c.code).append(t.flagged[i] ? "!" : "").append(' ')
                    .append(one(t.vl[i])).append('/').append(p.need(c));
        }
        int now = t.size == 0 ? 0 : t.at(0).tick;
        if (t.abN > 0) {
            int total = 0, b = 0;
            for (int k = 0; k < t.abN; k++) {
                int idx = (t.abHead - 1 - k + t.abTick.length) % t.abTick.length;
                if (now - t.abTick[idx] > 300) continue;
                total++;
                if (t.abBlocked[idx]) b++;
            }
            if (total > 0) sb.append(" §7ab ").append(b).append('/').append(total);
        }
        int eh = 0;
        for (int k = 0; k < Math.min(t.ehN, 8); k++) if (now - t.ehTick[k] <= 300) eh++;
        if (eh > 0 || t.ehPend > 0) sb.append(" §7eat-hit ").append(eh).append(t.ehPend > 0 ? "+" + t.ehPend + "?" : "");
        int os = Long.bitCount(t.osMask);
        if (os > 0) sb.append(" §7os ").append(os).append("/16");
        if (t.nsSpans > 0 || t.nsbSpans > 0) sb.append(" §7ns ").append(t.nsSpans).append("/3 ").append(t.nsbSpans).append("/2");
        if (t.runCount > 1) sb.append(" §7sc ").append(t.runCount);
        if (t.towerCount > 1) sb.append(" §7tower ").append(t.towerCount);
        int eg = eagleTaps(t, now), ds = eagleDs(t, now);
        if (eg > 0 || ds > 0) {
            sb.append(" §7eg ").append(eg).append('/').append(eagleNeed(t, now));
            if (ds > 0) sb.append(" ds ").append(ds);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- AutoBlock

    /**
     * A legit 1.8 client cannot attack while using an item (the attack presses are dropped while the sword is up),
     * so a legit block-hit drops the "using" flag around each hit. A hit is "blocked" when the player held a sword
     * and the flag stayed on in every tick from 3 before to 2 after the hit (a drop seen in a metadata packet counts
     * even when it was back on by the end of the tick). The server can still merge a short legit drop into one
     * tick, so 11 of the last 12 hits (10 on normal) within 15 s = one violation. Hits where the player moved
     * faster than blocking allows while "using" are skipped on careful: a 1.9+ client on Hypixel can look blocked
     * without really blocking (it sprints and never sends a release). On normal they count when the player was seen
     * dropping the block with the sword in hand (swordToggles), which a stuck 1.9+ client never does: an aura with
     * AutoBlock and NoSlow moves fast all the time and would never be judged otherwise.
     */
    static void autoBlock(Track t, Sample s, Params p) {
        int now = s.tick, w = 0;
        for (int i = 0; i < t.hitWaitN; i++) {
            int ht = t.hitWait[i];
            if (now - ht < 3) {
                t.hitWait[w++] = ht;
                continue;
            }
            if (!p.on(Check.AUTOBLOCK) || ht - t.firstTick < 40 || now - t.lastLag < 20) continue;
            Sample at = t.atTick(ht);
            if (at == null) continue;
            if (at.held == 2 && p.rateSafe) eatHit(t, at, ht, now, p); // fixed tick counts: normal speed only
            // the sword rule has a speed limit (1.9+ clients): only at normal playback speed
            if (ht < t.abCool || !p.rateSafe) continue;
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
                // moving faster than blocking allows: a 1.9+ client stuck "blocking", or an aura with NoSlow. Only on
                // normal, and only for players seen dropping the block with the sword still in hand (a stuck 1.9+
                // client never does) in a block run that is not stuck (200 ticks at most)
                if (Math.sqrt(dx * dx + dz * dz) / 10 > 0.15 && !(p.level == 1 && swordToggles(t, ht))) continue;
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

    /**
     * Follows the sword "using" flag: where the current run started, and drops of the flag with the sword kept in
     * hand for 2 more ticks (switching items also clears the flag, but then the sword is gone right after).
     */
    static void swordUse(Track t, Sample s) {
        Sample prev = t.size > 1 ? t.at(1) : null;
        boolean contiguous = prev != null && prev.tick == s.tick - 1;
        boolean was = contiguous && prev.using && prev.held == 1;
        if (s.using && s.held == 1 && !was) t.swordUseStart = s.tick;
        if (was && !s.using && s.held == 1) t.swordRelPend = s.tick;
        if (t.swordRelPend != Track.NEVER && s.tick - t.swordRelPend >= 2) {
            Sample mid = t.atTick(t.swordRelPend + 1);
            if (s.tick - t.swordRelPend == 2 && s.held == 1 && mid != null && mid.held == 1) {
                t.swordRel[t.swordRelN++ & 3] = t.swordRelPend;
            }
            t.swordRelPend = Track.NEVER;
        }
    }

    /** At least 2 sword drops (kept in hand) in the last 30 s and the block run of this hit is 200 ticks or shorter. */
    static boolean swordToggles(Track t, int ht) {
        if (t.swordUseStart == Track.NEVER || ht - t.swordUseStart > 200 || t.swordUseStart > ht) return false;
        int n = Math.min(t.swordRelN, 4), c = 0;
        for (int i = 0; i < n; i++) if (ht - t.swordRel[i] <= 600 && t.swordRel[i] <= ht) c++;
        return c >= 2;
    }

    /**
     * A hit that landed while eating or drinking. A 1.8 client (and a 1.9+ one) drops every attack
     * press while an item is in use, so this cannot happen legit: the "using" flag must have been on without a
     * break (no drop seen even in a metadata packet) for 7+ ticks up to the hit and 2 ticks after it.
     *
     * The server can merge a legit "stop eating, hit, eat again" into one tick (no drop is ever sent), but eating
     * again restarts the 32-tick eat on the server. So food hits only count when the flag run they are in ends
     * after 28-34 ticks with the food eaten (one eat finished without a restart; longer runs may also be a stale
     * flag): 2 such hits within 15 s = one violation. Bows are not judged: a legit "shoot, punch, draw again" merged into one tick
     * looks the same and has no fixed length.
     */
    static void eatHit(Track t, Sample at, int ht, int now, Params p) {
        for (int k = ht + 1; k <= ht + 2; k++) {
            Sample q = t.atTick(k);
            if (q == null || !q.using || q.held != at.held) return;
        }
        int run = 0;
        boolean start = false;
        for (int k = ht; k >= ht - 40; k--) {
            Sample q = t.atTick(k);
            if (q == null) break;
            if (!q.using || q.held != at.held) {
                start = true;
                break;
            }
            run++;
        }
        if (run < 7 || !start || run > 34) return;
        int runStart = ht - run + 1;
        if (t.ehPend > 0 && t.ehPendRun != runStart) t.ehPend = 0;
        if (t.ehPend == 0) t.ehEnd = Track.NEVER;
        t.ehPendRun = runStart;
        t.ehPendHit = ht;
        t.ehPendCount = at.heldCount;
        t.ehPend++;
    }

    /**
     * Food hits waiting for the end of their flag run (see eatHit). Runs after autoBlock each tick. The run must end
     * 28-34 ticks after it started AND the eat must have finished: the held stack got smaller (or is gone) within 2
     * ticks of the end. A legit stop-hit-eat merged into one tick restarts the eat, so its run either ends early
     * without eating anything or goes on for 39+ ticks.
     */
    static void eatRunEnd(Track t, Sample s, Params p) {
        if (t.ehPend == 0) return;
        if (t.ehEnd == Track.NEVER) {
            if (s.using && s.held == 2) {
                if (s.tick - t.ehPendRun > 34) t.ehPend = 0;
                return;
            }
            t.ehEnd = s.tick;
        }
        int len = t.ehEnd - t.ehPendRun;
        boolean ate = s.held == 0 || (s.held == 2 && s.heldCount < t.ehPendCount);
        if (len < 28 || len > 34 || s.tick - t.ehEnd > 2) {
            t.ehPend = 0;
            return;
        }
        if (!ate) return;
        if (p.on(Check.AUTOBLOCK)) {
            for (int i = 0; i < t.ehPend; i++) eatHitCount(t, p, t.ehPendHit, s.tick);
        }
        t.ehPend = 0;
    }

    private static void eatHitCount(Track t, Params p, int ht, int now) {
        t.ehTick[t.ehN++ & 7] = ht;
        int n = Math.min(t.ehN, 8), c = 0;
        for (int i = 0; i < n; i++) if (now - t.ehTick[i] <= 300) c++;
        if (c >= 2) {
            violation(t, Check.AUTOBLOCK, p, "食事中に{0}回攻撃", c);
            t.ehN = 0;
        }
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
            t.nsbSpans = 0;
            t.nsbDone = false;
            t.nsbSpeed = 0f;
        }
        t.wasUsing = s.using;
        if (!s.using || t.useStart == Track.NEVER || !p.on(Check.NOSLOW)) return;
        int age = now - t.useStart;
        // food / potions take 32 ticks: later the flag may be a stale one the server never cleared
        if (s.held == 2 && age > 31) return;
        noSlowSprint(t, s, p, age);
        if (t.nsDone || age < 10 || (age - 10) % 6 != 0) return;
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

    /**
     * NoSlow B (the signal other client-side detectors use): the sprint flag stays on while eating / drawing a bow.
     * A 1.8 client drops sprinting the tick an item use starts; a newer client may keep the flag but still moves at
     * the using speed (0.2x). Judged from 12 ticks into one use (air momentum of a sprint-jump, even with Speed II,
     * is below the bar by then), every 6 ticks: sprint flag and using in all 6 ticks, nothing that pushes, and
     * 0.20 b/t x effects or faster, on the ground or in the air. Two such spans in a row = one violation.
     * Swords are not judged (1.9+ clients on Hypixel can look blocked while they really sprint).
     */
    static void noSlowSprint(Track t, Sample s, Params p, int age) {
        if (t.nsbDone || (s.held != 2 && s.held != 3) || age < 18 || (age - 18) % 6 != 0) return;
        boolean ok = clean(t, 6, 20);
        double m = 1;
        if (ok) {
            for (int i = 0; i <= 6 && ok; i++) {
                Sample q = t.at(i);
                if (!q.using || !q.sprint || q.held != s.held) ok = false;
                m = Math.max(m, q.speedMul);
            }
        }
        double hs = ok ? hspeed(t, 6) : 0;
        if (ok && hs >= 0.20 * m) {
            t.nsbSpans++;
            t.nsbSpeed = (float) Math.max(t.nsbSpeed, hs);
            if (t.nsbSpans >= 2) {
                violation(t, Check.NOSLOW, p, s.held == 2 ? "ダッシュのまま食事中に {0} ブロック/秒で移動"
                        : "ダッシュのまま弓を引きながら {0} ブロック/秒で移動", one(t.nsbSpeed * 20));
                t.nsbDone = true;
            }
        } else {
            t.nsbSpans = 0;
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
        if (t.towerCount > 0 && now - t.towerLastTick > 15) t.towerCount = 0;
        if (t.towerCount > 0) t.towerMaxMul = Math.max(t.towerMaxMul, s.speedMul);
        for (int i = 0; i < t.placeN; i++) {
            int y = t.placeY[i];
            tower(t, s, p, y);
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

    /**
     * Tower: blocks placed under the feet, each one exactly one higher than the last, within 15 ticks of each other.
     * A legit jump-tower needs a whole jump per block (about 10 ticks: rise above the next block, place, land);
     * 8+ blocks at 7 ticks a block or faster on average = one violation per tower. Any effect (Jump Boost shows as a
     * visible effect) or a push switches it off.
     */
    static void tower(Track t, Sample s, Params p, int y) {
        int now = s.tick;
        if (t.towerCount > 0 && y == t.towerY) return;   // the same height again (a second block next to it)
        if (t.towerCount == 0 || y != t.towerY + 1) {
            t.towerCount = 1;
            t.towerY = y;
            t.towerFirstTick = t.towerLastTick = now;
            t.towerMaxMul = s.speedMul;
            t.towerDone = false;
            return;
        }
        t.towerCount++;
        t.towerY = y;
        t.towerLastTick = now;
        if (t.towerDone || t.towerCount < 8 || !p.on(Check.SCAFFOLD) || p.special || !p.rateSafe) return;
        if (Math.max(t.towerMaxMul, s.speedMul) > 1.01f || !cleanSince(t, t.towerFirstTick, 30)) return;
        double per = (now - t.towerFirstTick) / (double) (t.towerCount - 1);
        if (per <= 7.0) {
            violation(t, Check.SCAFFOLD, p, "{0}段のタワーを毎秒{1}個で積んだ", t.towerCount, one(20.0 / Math.max(0.5, per)));
            t.towerDone = true;
        }
    }

    // ---------------------------------------------------------------- Eagle

    /**
     * Eagle / "legit scaffold" assists: the cheat taps sneak for 1-2 ticks exactly at the block edge and lets go the
     * tick the block is placed, again and again. A legit ninja / shift bridger holds sneak longer (3+ ticks) and places
     * WHILE crouched; a legit breezily / god bridger does not sneak at all.
     *
     * A "tap" is a crouch of 1-2 ticks while holding a block (at the release), looking down (pitch 65+ at both ends),
     * nothing that pushes since 30 ticks before it (eagleClean), no swing inside it (a swing in its first tick is allowed: with
     * replay / bunched packets a place just before the sneak press lands in the same tick) and a swing on the release
     * tick or the one after; only judged when the tick before the release had a move packet (else a place on the
     * last crouch tick can arrive bunched on the release tick).
     *
     * Two more signs of the cheat (normal players do not do them): a "double shift" (eagleDouble: sneak let go and
     * pressed again within 1-2 ticks while bridging, the assist releasing and grabbing sneak again at a step-up), worth
     * 1.5 taps; and "shift skip" (eagleNeed: placing many blocks but sneaking on at most half of them, the sneaks that
     * do happen mostly 1-2 tick taps), which lowers the taps needed from 6 to 5.
     *
     * Over the last 10 s (200 ticks): 6 taps, or under that taps + 1.5 x double shifts reaching 6 (5 with shift skip)
     * counting only taps with the swing on the release tick itself (3+ of them, 60%+ of all crouches), at least 3
     * real taps, the taps 60%+ of all crouches (crouches of 5+ ticks over a jump or a step-up are left out) = one
     * violation; while that holds, every further tap or double shift = another one (two flag the player). Not while
     * someone clicks faster than 9 a second (a spam-clicker swings on almost every tick, so a swing on the release
     * proves nothing), not in modes with abilities and only at a known 1x speed (lengths in ticks).
     */
    static void eagle(Track t, Sample s, Params p) {
        int now = s.tick;
        Sample prev = t.size > 1 ? t.at(1) : null;
        boolean contiguous = prev != null && prev.tick == now - 1;
        // a release seen last tick (or earlier, with a missed tick): its swing may come one tick later
        if (t.egPendRel != Track.NEVER && now > t.egPendRel) {
            eagleJudge(t, p, t.egPendStart, t.egPendRel, now);
            t.egPendRel = Track.NEVER;
        }
        eagleDoubleJudge(t, p, now);
        // shift skip: a place = a swing holding a block, looking down, while moving (0.2+ blocks in 4 ticks)
        if (s.heldBlock && s.pitch >= 65f && t.swungIn(now, now)) {
            Sample b = t.atTick(now - 4);
            if (b != null) {
                double dx = s.x - b.x, dz = s.z - b.z;
                if (dx * dx + dz * dz >= 0.04) {
                    t.egPl[t.egPlHead] = now;
                    t.egPlHead = (t.egPlHead + 1) & 127;
                    if (t.egPlN < 128) t.egPlN++;
                }
            }
        }
        if (s.sneak) {
            // a crouch whose start was not seen (missed tick, first sample) is never judged
            if (!contiguous) {
                t.egStart = Track.NEVER;
                t.egLastRel = Track.NEVER;
            } else if (!prev.sneak) {
                t.egStart = now;
                eaglePress(t, now);
            }
        } else {
            if (contiguous && prev.sneak && t.egStart != Track.NEVER) {
                t.egPendStart = t.egStart;
                t.egPendRel = now;
                eagleCrouch(t, s, t.egStart, now);
                t.egLastRel = now;
                t.egLastRelStart = t.egStart;
            } else if (!contiguous || prev.sneak) {
                t.egLastRel = Track.NEVER;
            }
            t.egStart = Track.NEVER;
        }
    }

    static void eagleJudge(Track t, Params p, int start, int rel, int now) {
        if (!p.on(Check.EAGLE) || p.special || !p.rateSafe || !eagleClean(t, start)) return;
        int len = rel - start;
        boolean tap = false;
        if (len <= 2) {
            Sample a = t.atTick(start), r = t.atTick(rel);
            if (a == null || r == null) return;
            // the tick before the release must have had a move packet: the server sends a swing as soon as it handles
            // it and the moves at the end of its tick, so then a swing there would have shown there. Without one
            // (2-tick replay packets, an observer under 20 FPS) a place on the last crouch tick arrives bunched on the
            // release tick and looks like a tap: the crouch is not judged at all (neither tap nor non-tap).
            Sample b = t.atTick(rel - 1);
            if (b == null || !b.updated) return;
            tap = r.heldBlock && Math.min(a.pitch, r.pitch) >= 65f
                    && (len < 2 || !t.swungIn(start + 1, rel - 1)) && t.swungIn(rel, rel + 1);
        } else if (len > 4) {
            // a long crouch over a jump or a step-up (towering, climbing a staircase): not part of the ratio
            if (eagleJump(t, start, rel)) return;
        }
        t.egRel[t.egHead] = rel;
        t.egTap[t.egHead] = tap;
        t.egExact[t.egHead] = tap && t.swungIn(rel, rel);
        t.egHead = (t.egHead + 1) & 31;
        if (t.egN < 32) t.egN++;
        if (!tap) return;
        t.egSince++;
        eagleEvidence(t, p, now);
    }

    /** Off the ground or more than 0.3 up at some tick of [start - 1, rel]: a crouch over a jump or a step-up. */
    static boolean eagleJump(Track t, int start, int rel) {
        double minY = Double.MAX_VALUE;
        for (int k = start - 1; k <= rel; k++) {
            Sample q = t.atTick(k);
            if (q == null) continue;
            if (!q.support || q.y - minY > 0.3) return true;
            minY = Math.min(minY, q.y);
        }
        return false;
    }

    /** A new tap or double shift: judges the last 10 s. */
    static void eagleEvidence(Track t, Params p, int now) {
        int taps = 0, all = 0, exact = 0;
        for (int k = 0; k < t.egN; k++) {
            int idx = (t.egHead - 1 - k) & 31;
            if (now - t.egRel[idx] > 200) continue;
            all++;
            if (t.egTap[idx]) taps++;
            if (t.egExact[idx]) exact++;
        }
        int ds = eagleDs(t, now);
        // at least 3 real taps, taps 60%+ of the crouches; under 6 taps the rest (double shifts, the lower shift-skip
        // need) only counts with taps whose swing was on the release tick itself: placing every 3-4 ticks, a random
        // short sneak gets a swing on the release or the tick after by chance about half the time
        if (taps < 3 || taps * 10 < all * 6) return;
        if (taps < 6 && (exact < 3 || exact * 2 + ds * 3 < eagleNeed(t, now) * 2 || exact * 10 < all * 6)) return;
        // a spam-clicker (9+ a second) swings on nearly every tick: the swing on the release is no evidence then
        if (t.swingCount(now - 60, now) > 27) return;
        boolean recent = t.egLastV != Track.NEVER && now - t.egLastV <= 200;
        if (recent && t.egSince < 1) return;
        if (ds > 0) violation(t, Check.EAGLE, p, "しゃがみ{0}回中{1}回が一瞬だけで、立った瞬間にブロックを設置・すぐしゃがみ直し{2}回", all, taps, ds);
        else violation(t, Check.EAGLE, p, "しゃがみ{0}回中{1}回が一瞬だけで、立った瞬間にブロックを設置", all, taps);
        t.egLastV = now;
        t.egSince = 0;
    }

    /**
     * Shift skip: in the last 10 s 20+ places, crouches on at most half of them, and the crouches (leaving out long
     * ones over a jump) 60%+ 1-2 tick taps: the assist only sneaks at the edges it needs. Then 5 taps are enough, else 6.
     * A legit ninja bridger crouches on every block (and longer), a breezily bridger does not crouch at all.
     */
    static int eagleNeed(Track t, int now) {
        int pl = 0;
        for (int k = 0; k < t.egPlN; k++) {
            if (now - t.egPl[(t.egPlHead - 1 - k) & 127] > 200) break;
            pl++;
        }
        if (pl < 20) return 6;
        int cr = 0, sh = 0, jump = 0;
        for (int k = 0; k < t.egCrN; k++) {
            int idx = (t.egCrHead - 1 - k) & 127;
            if (now - t.egCrRel[idx] > 200) break;
            cr++;
            if (t.egCrKind[idx] == 1) sh++;
            else if (t.egCrKind[idx] == 2) jump++;
        }
        int flat = cr - jump;
        return cr * 2 <= pl && flat > 0 && sh * 10 >= flat * 6 ? 5 : 6;
    }

    /** Every crouch while bridging (holding a block, looking down at the release), for shift skip. */
    static void eagleCrouch(Track t, Sample r, int start, int rel) {
        if (!r.heldBlock || r.pitch < 65f) return;
        int len = rel - start;
        t.egCrRel[t.egCrHead] = rel;
        t.egCrKind[t.egCrHead] = (byte) (len <= 2 ? 1 : len > 4 && eagleJump(t, start, rel) ? 2 : 0);
        t.egCrHead = (t.egCrHead + 1) & 127;
        if (t.egCrN < 128) t.egCrN++;
    }

    /**
     * A sneak press (seen, the tick before had no sneak). When it comes 1-2 ticks after the last release it may be a
     * double shift. The real release came after the last move packet before the release tick (the sneak was still on
     * there), so the real gap is at most press - that packet - 1: only when that is 2 or less. With 2-tick packets
     * (a replay, a slow observer) sneak changes show only on packet ticks, so a 3-tick gap can look like 2: this bound
     * rejects it (a 1-tick gap can only show when the change came by itself, i.e. it is real; a quick off-on inside
     * one packet interval is invisible, never faked).
     */
    static void eaglePress(Track t, int now) {
        int rel = t.egLastRel, first = t.egLastRelStart;
        int last = t.egPr[(t.egPrHead - 1) & 3], before = t.egPr[(t.egPrHead - 2) & 3];
        t.egPr[t.egPrHead] = now;
        t.egPrHead = (t.egPrHead + 1) & 3;
        if (rel == Track.NEVER || first == Track.NEVER || last != first || now - rel > 2 || t.egDsPendN >= 4) return;
        int fresh = Track.NEVER;
        for (int k = rel - 1; k >= rel - 3; k--) {
            Sample q = t.atTick(k);
            if (q == null) break;
            if (q.updated) {
                fresh = k;
                break;
            }
        }
        if (fresh == Track.NEVER || now - fresh - 1 > 2) return;
        int i = t.egDsPendN++;
        t.egDsRelP[i] = rel;
        t.egDsPressP[i] = now;
        t.egDsFirstP[i] = first;
        t.egDsBeforeP[i] = before;
    }

    /**
     * Double shifts waiting 6 ticks after their press (judged at press + 7, after a press at press + 6 was recorded).
     * One counts when: no other press within those 6 ticks and the
     * crouch before it started 6+ ticks after the press before (a teabag / sneak spam toggles all the time), a swing
     * (place) within 4 ticks of the release, holding a block and looking down (65+) at the first press, the release and
     * the new press, nothing that pushes since 30 ticks before (eagleClean).
     */
    static void eagleDoubleJudge(Track t, Params p, int now) {
        int w = 0;
        for (int i = 0; i < t.egDsPendN; i++) {
            int rel = t.egDsRelP[i], press = t.egDsPressP[i], first = t.egDsFirstP[i], before = t.egDsBeforeP[i];
            if (now - press < 7) {
                t.egDsRelP[w] = rel;
                t.egDsPressP[w] = press;
                t.egDsFirstP[w] = first;
                t.egDsBeforeP[w] = before;
                w++;
                continue;
            }
            if (!p.on(Check.EAGLE) || p.special || !p.rateSafe || !eagleClean(t, first)) continue;
            boolean spam = before != Track.NEVER && first - before < 6;
            for (int k = 0; k < 4 && !spam; k++) {
                int q = t.egPr[k];
                if (q != Track.NEVER && q > press && q <= press + 6) spam = true;
            }
            if (spam || !t.swungIn(rel - 4, rel + 4)) continue;
            Sample a = t.atTick(first), r = t.atTick(rel), b = t.atTick(press);
            if (a == null || r == null || b == null || !a.heldBlock || !r.heldBlock || !b.heldBlock) continue;
            if (Math.min(a.pitch, Math.min(r.pitch, b.pitch)) < 65f) continue;
            t.egDs[t.egDsHead] = rel;
            t.egDsHead = (t.egDsHead + 1) & 7;
            if (t.egDsN < 8) t.egDsN++;
            t.egSince++;
            eagleEvidence(t, p, now);
        }
        t.egDsPendN = w;
    }

    /**
     * Like cleanSince, but a lag mark only matters from the crouch start on: it is the catch-up packet after a
     * silence, which bunches what happened during the silence (a crouch starting after it is timed normally).
     * Only timing is judged here, not movement, so ice does not matter. In a replay the 2-tick packets leave a
     * walking player silent for 4 ticks now and then, which cleanSince takes as lag for 2 s.
     */
    static boolean eagleClean(Track t, int start) {
        if (t.size == 0 || start - t.firstTick < 40 || t.lastLag >= start) return false;
        if (t.lastHurt >= start - 30 || t.lastTeleport >= start - 40 || t.lastRide >= start - 40) return false;
        return t.lastEnv < start - 10;
    }

    /** Taps in the last 10 s (for /fzac debug). */
    static int eagleTaps(Track t, int now) {
        int c = 0;
        for (int k = 0; k < t.egN; k++) {
            int idx = (t.egHead - 1 - k) & 31;
            if (now - t.egRel[idx] <= 200 && t.egTap[idx]) c++;
        }
        return c;
    }

    /** Double shifts in the last 10 s. */
    static int eagleDs(Track t, int now) {
        int c = 0;
        for (int k = 0; k < t.egDsN; k++) if (now - t.egDs[(t.egDsHead - 1 - k) & 7] <= 200) c++;
        return c;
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
