package dev.fzkc.fzhud.anticheat;

/**
 * The four checks, judged like the Mellow mod's anticheat: NoSlow, AutoBlock, Eagle and Scaffold. Each looks at
 * one other player's client-side entity fields once per client tick (Sample) and adds to that player's violation
 * level (Track.vl) for the check; violation levels never go down. Written from a description of Mellow's
 * behaviour (conditions and numbers), not from its code.
 */
public final class Checks {
    private Checks() {}

    /** Item ids of the five swords (iron, wood, stone, diamond, gold). */
    private static final int[] SWORD_IDS = {267, 268, 272, 276, 283};

    /**
     * One tick of one player: first the tracking (positions, swing / sneak / block edges), then the checks that are
     * switched on. tick = a counter that goes up by one every client tick; now = the time in ms.
     */
    public static void tick(Track t, Sample s, Params p, int tick, long now) {
        t.lastSeen = tick;
        track(t, s, tick, now);
        if (p.on(Check.NOSLOW)) noSlow(t, s, p, now);
        if (p.on(Check.AUTOBLOCK)) autoBlock(t, s, p, now);
        if (p.on(Check.EAGLE)) eagle(t, s, p, tick);
        if (p.on(Check.SCAFFOLD)) scaffold(t, s, p, tick);
    }

    private static void track(Track t, Sample s, int tick, long now) {
        t.addPos(s.x, s.y, s.z, now);
        t.lastX = s.prevX;
        t.lastY = s.prevY;
        t.lastZ = s.prevZ;
        if (s.swinging && !t.wasSwinging) t.lastSwingTick = tick;
        t.wasSwinging = s.swinging;
        if (s.sneak && !t.wasSneaking) {
            t.crouchStart = tick;
        } else if (!s.sneak && t.wasSneaking) {
            t.crouchEnd = tick;
            if (t.crouchStart > 0) t.addCrouch(tick - t.crouchStart);
        }
        t.wasSneaking = s.sneak;
        if (s.blocking && !t.wasBlocking) t.blockStart = now;
        t.wasBlocking = s.blocking;
    }

    private static void add(Track t, Check c, double v, Params p) {
        t.vl[c.ordinal()] += v;
        if (p.listener != null) p.listener.added(t, c);
    }

    // ---------------------------------------------------------------- NoSlow

    private static void noSlow(Track t, Sample s, Params p, long now) {
        boolean slowItem = (s.blocking && s.sword) || (s.using && s.foodOrBow);
        boolean cond = slowItem && s.sprint && !s.riding;
        if (cond) {
            if (!t.nsActive) {
                t.nsStart = now;
                t.nsActive = true;
            }
        } else {
            t.nsActive = false;
        }
        if (t.nsActive && now - t.nsStart > 200) {
            add(t, Check.NOSLOW, 1, p);
            t.nsActive = false;
        }
    }

    // ---------------------------------------------------------------- AutoBlock

    static boolean swordId(int id) {
        for (int i : SWORD_IDS) if (i == id) return true;
        return false;
    }

    private static void autoBlock(Track t, Sample s, Params p, long now) {
        boolean swordHeld = swordId(s.itemId);
        if (s.swingProgress > 0f && (!t.abAny || now - t.abLastSwing > 100)) {
            boolean before = s.blocking && t.blockStart > 0 && now - t.blockStart >= 150;
            t.addSwingRecord(now, before);
            t.abAny = true;
            t.abLastSwing = now;
        }
        int count = 0;
        for (int i = 0; i < t.abSize; i++) {
            long age = now - t.abTime[i];
            if (t.abAfter[i] < 0) {
                if (age >= 150 && age <= 200) t.abAfter[i] = (byte) (s.blocking ? 1 : 0);
                else if (age > 200) t.abAfter[i] = 0;
            }
            if (age < 1000 && t.abAfter[i] >= 0 && swordHeld && t.abBefore[i] && t.abAfter[i] == 1) count++;
        }
        if (count >= 2) add(t, Check.AUTOBLOCK, 1, p);
    }

    // ---------------------------------------------------------------- Eagle

    private static void eagle(Track t, Sample s, Params p, int tick) {
        double dx = s.x - t.lastX, dz = s.z - t.lastZ;
        double moveYaw = wrap(Math.toDegrees(Math.atan2(-dx, dz)) - s.yaw);
        int crouchLen = t.crouchEnd - t.crouchStart;
        boolean quick = crouchLen >= 1 && crouchLen <= 2;
        boolean swingOnRelease = t.lastSwingTick >= t.crouchEnd && t.lastSwingTick <= t.crouchEnd + 1;
        boolean lookingDown = s.pitch >= 70f, extreme = s.pitch >= 85f;
        boolean backwards = Math.abs(moveYaw) >= 90, directlyBack = Math.abs(moveYaw) >= 160;
        boolean flagged = false;
        if (lookingDown && s.block) {
            if (quick && swingOnRelease) {
                double consistency = 0;
                if (t.crouchN >= 3) {
                    double m = (t.crouchDur[0] + t.crouchDur[1] + t.crouchDur[2]) / 3.0, v = 0;
                    for (int i = 0; i < 3; i++) v += (t.crouchDur[i] - m) * (t.crouchDur[i] - m);
                    v /= 3;
                    consistency = clamp(1 - v / 4);
                }
                if (tick - t.egLastTick > 15) t.egPattern = 0;
                t.egPattern++;
                t.egLastTick = tick;
                if (t.egPattern >= 2) {
                    t.egConsecutive++;
                    double v = 2 * (extreme ? 1.5 : 1) * (t.lastSwingTick == t.crouchEnd ? 1.4 : 1)
                            * (directlyBack ? 1.8 : backwards ? 1.5 : 1) * (1 + consistency * 0.5)
                            * (1 + Math.min(t.egConsecutive, 5) * 0.15);
                    add(t, Check.EAGLE, v, p);
                    flagged = true;
                    t.egPattern = 0;
                }
            } else if (t.lastSwingTick == tick && t.crouchEnd >= tick - 1 && t.crouchStart == t.crouchEnd - 1) {
                t.egConsecutive++;
                double v = 3.5 * (extreme ? 1.6 : s.pitch >= 80f ? 1.3 : 1) * (directlyBack ? 1.5 : backwards ? 1.2 : 1)
                        * (1 + Math.min(t.egConsecutive, 5) * 0.15);
                add(t, Check.EAGLE, v, p);
                flagged = true;
                t.egPattern = 0;
            }
        }
        if (!flagged) {
            if (tick - t.egLastTick > 15) t.egPattern = 0;
            if (t.egConsecutive > 0) t.egConsecutive--;
        }
    }

    // ---------------------------------------------------------------- Scaffold

    private static void scaffold(Track t, Sample s, Params p, int tick) {
        if (s.riding || t.hSize < 5) return;
        int c = t.pos(0), p1 = t.pos(1), p2 = t.pos(2), p3 = t.pos(3), p4 = t.pos(4);
        double dx = (t.hx[c] - t.hx[p1]) * 20, dz = (t.hz[c] - t.hz[p1]) * 20;
        double speedSq = dx * dx + dz * dz, speed = Math.sqrt(speedSq);
        double dy1 = t.hy[p1] - t.hy[p2], dy2 = t.hy[p3] - t.hy[p4];
        double speedY = dy1 * 20, accelY = 50 * (dy1 - dy2);
        double moveAngle = Math.toDegrees(Math.atan2(dz, dx)) - 90;
        double look = wrap(s.yaw);
        double angleDiff = (moveAngle - look + 360) % 360;
        if (angleDiff > 180) angleDiff -= 360;
        int type = 0;
        double base = 0;
        if (s.swinging && s.hurtTime == 0 && s.pitch > 50f && speedSq > 9 && s.block && Math.abs(angleDiff) > 165
                && speedSq < 100 && Math.abs(accelY) >= 0.001) {
            double pitchF = clamp((s.pitch - 50) / 40.0), angleF = clamp((Math.abs(angleDiff) - 165) / 15.0);
            if (speedY >= 4 && speedY <= 15 && accelY > -25) {
                double sev = pitchF * 0.3 + angleF * 0.3 + clamp((speedY - 4) / 11.0) * 0.3 + clamp((accelY + 25) / 25.0) * 0.1;
                type = 1;
                base = 3 + sev * 3;
            } else if (speedY >= -1 && speedY <= 4 && Math.abs(speedY) > 0.005 && speedSq > 25) {
                double sev = pitchF * 0.3 + angleF * 0.3 + clamp((speed - 5) / 5.0) * 0.4;
                type = 2;
                base = 3 + sev * 3;
            }
        }
        if (type != 0) {
            int consecutive = type == t.scType && tick - t.scTick < 40 ? t.scConsecutive + 1 : 0;
            t.scType = type;
            t.scTick = tick;
            t.scConsecutive = consecutive;
            add(t, Check.SCAFFOLD, base * (1 + Math.min(consecutive, 5) * 0.2), p);
        } else if (tick - t.scTick > 60) {
            t.scConsecutive = 0;
        }
    }

    // ---------------------------------------------------------------- helpers

    /** An angle in degrees wrapped to [-180, 180). */
    static double wrap(double a) {
        a %= 360;
        if (a >= 180) a -= 360;
        if (a < -180) a += 360;
        return a;
    }

    private static double clamp(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    /** /fzac debug: "Eagle 37.4/10 Scaffold 12.0/10" (checks with a violation level only), "" for none. */
    static String vlText(Track t, Params p, boolean colours) {
        StringBuilder sb = new StringBuilder();
        for (Check c : Check.ALL) {
            double v = t.vl(c);
            if (v <= 0 || !p.on(c)) continue;
            if (sb.length() > 0) sb.append(' ');
            if (colours) sb.append(v >= p.threshold ? "§c" : c.colour);
            sb.append(c.label).append(' ').append(String.format(java.util.Locale.ROOT, "%.1f/%s", v, num(p.threshold)));
            if (colours) sb.append("§r");
        }
        return sb.toString();
    }

    static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** The highest violation level of the checks switched on (for sorting /fzac debug). */
    static double maxVl(Track t, Params p) {
        double m = 0;
        for (Check c : Check.ALL) if (p.on(c)) m = Math.max(m, t.vl(c));
        return m;
    }
}
