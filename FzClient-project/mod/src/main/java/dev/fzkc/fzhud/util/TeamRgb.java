package dev.fzkc.fzhud.util;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Team;

/**
 * The colour of an entity's scoreboard team (the last colour code of the team prefix, as the server colours the name:
 * "§c" for the red team in Bed Wars) as RGB, for the hitbox frame and the nametag background. -1 when the entity has
 * no team colour.
 */
public final class TeamRgb {
    private TeamRgb() {}

    /** The 16 chat colours (§0 .. §f) as RGB. */
    private static final int[] RGB = {
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF
    };

    /** DevTest: -1 = ask Stats.onHypixel, 0 = not Hypixel, 1 = Hypixel. */
    public static volatile int devHypixel = -1;

    /**
     * Hypixel gives everyone a scoreboard team outside games too (the rank colour in main lobbies, grey in a game's
     * waiting lobby), so there the teams are not game teams: only a started game counts. Other servers: always.
     */
    public static boolean teamsAreReal() {
        boolean hy = devHypixel >= 0 ? devHypixel == 1 : dev.fzkc.fzhud.stats.Stats.onHypixel();
        return !hy || dev.fzkc.fzhud.stats.GamePhase.started();
    }

    /** The team colour of this entity as 0xRRGGBB, or -1 (no team, or Hypixel outside a started game). */
    public static int of(Entity e) {
        if (!(e instanceof EntityLivingBase)) return -1;
        if (!teamsAreReal()) return -1;
        Team t = ((EntityLivingBase) e).getTeam();
        if (!(t instanceof ScorePlayerTeam)) return -1;
        return ofPrefix(((ScorePlayerTeam) t).getColorPrefix());
    }

    /** The last colour code in a team prefix as RGB, or -1. */
    public static int ofPrefix(String p) {
        if (p == null) return -1;
        for (int i = p.length() - 2; i >= 0; i--) {
            if (p.charAt(i) != '§') continue;
            int k = "0123456789abcdef".indexOf(Character.toLowerCase(p.charAt(i + 1)));
            if (k >= 0) return RGB[k];
        }
        return -1;
    }

    /** The colour made lighter (f > 1) or darker (f < 1); each channel stays in 0..255. */
    public static int bright(int rgb, float f) {
        if (Math.abs(f - 1f) < 0.001f) return rgb & 0xFFFFFF;
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        if (f > 1f) {   // lighter: towards white, so pure colours (0xFF5555) still change
            float k = f - 1f;
            r += Math.round((255 - r) * k);
            g += Math.round((255 - g) * k);
            b += Math.round((255 - b) * k);
        } else {
            r = Math.round(r * f);
            g = Math.round(g * f);
            b = Math.round(b * f);
        }
        return (Math.min(255, Math.max(0, r)) << 16) | (Math.min(255, Math.max(0, g)) << 8) | Math.min(255, Math.max(0, b));
    }
}
