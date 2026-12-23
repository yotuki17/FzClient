package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;

import dev.fzkc.fzhud.render.R;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.Team;
import org.lwjgl.opengl.GL11;

/** Player nametags drawn like the latest Minecraft or with a soft rounded "bubble" (see {@link #latest}). Same visibility rules as vanilla. */
public final class Nametags {
    private Nametags() {}

    /** Mirrors vanilla canRenderName for players. */
    public static boolean canRender(EntityPlayer entity) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP self = mc.thePlayer;
        if (self == null) return false;
        if (entity != self) {
            Team team = entity.getTeam();
            Team own = self.getTeam();
            if (team != null) {
                switch (team.getNameTagVisibility()) {
                    case NEVER: return false;
                    case HIDE_FOR_OTHER_TEAMS: return own == null || team.isSameTeam(own);
                    case HIDE_FOR_OWN_TEAM: return own == null || !team.isSameTeam(own);
                    case ALWAYS:
                    default: return true;
                }
            }
        }
        RenderManager rm = mc.getRenderManager();
        boolean selfOk = entity != rm.livingPlayer
                || (Modules.tagSelf.get() && mc.gameSettings.thirdPersonView != 0 && !inInventory);
        return Minecraft.isGuiEnabled() && selfOk && !entity.isInvisibleToPlayer(self)
                && entity.riddenByEntity == null;
    }

    /** Your picture in the inventory is being drawn: the game shows no name there. */
    public static boolean inInventory;

    /**
     * A player's tag texts, rebuilt once per tick instead of every frame. Getting a player's display name builds
     * new chat components with a click and an NBT hover text each time, which adds up with many players in view.
     */
    private static final class Tag {
        int tick = Integer.MIN_VALUE;
        String name;
        int belowTick = Integer.MIN_VALUE;
        ScoreObjective belowObjective;
        String below;
        int lastSeen;
    }

    private static final java.util.IdentityHashMap<EntityPlayer, Tag> TAGS = new java.util.IdentityHashMap<>();
    private static net.minecraft.world.World tagsWorld;
    private static int tagsCleanedAt;

    private static Tag tag(EntityPlayer entity) {
        Minecraft mc = Minecraft.getMinecraft();
        int now = dev.fzkc.fzhud.util.Stamp.ticks;
        if (mc.theWorld != tagsWorld) {
            TAGS.clear();
            tagsWorld = mc.theWorld;
        }
        if (now - tagsCleanedAt >= 200 || now < tagsCleanedAt) {
            // forget players that haven't been drawn for 5 seconds (they left or went out of view)
            tagsCleanedAt = now;
            TAGS.values().removeIf(tag -> now - tag.lastSeen > 100);
        }
        Tag t = TAGS.get(entity);
        if (t == null) {
            t = new Tag();
            TAGS.put(entity, t);
        }
        t.lastSeen = now;
        if (t.tick != now) {
            t.tick = now;
            t.name = entity.getDisplayName().getFormattedText();
        }
        return t;
    }

    /**
     * The "最新版" look follows what the latest Minecraft (1.21.2 and later, still the same in 26.x) does for a name:
     * <ul>
     *   <li>scale 0.025 (1.8: 0.02666667), at the same place (height + 0.5 above the feet);</li>
     *   <li>a square box of 25 % black (text background opacity 0.25 -> (int) (0.25 * 255) = 0x3F alpha), 1 pixel
     *       around the text, 1 pixel more below than 1.8;</li>
     *   <li>standing: the box and the text at half white (alpha 0x7F, 1.8 had 0x20) through walls, then the text in
     *       full white on top (depth tested, no box); sneaking: one depth-tested pass at half white with the box;</li>
     *   <li>no text shadow; the below-name score line 9 * 1.15 * 0.025 lower, and shown while sneaking too.</li>
     * </ul>
     * Unlike the latest version the text stays full bright (it is not dimmed by the light where the player stands),
     * so names stay easy to read in dark places. The 32 / 64 block range and the below-name 10 block range are the same.
     */
    public static boolean latest() {
        return Modules.tagStyle.get() == 0;
    }

    private static final float SCALE = 0.02666667f, SCALE_LATEST = 0.025f;
    /** Through-wall text colour (half white in the latest versions, nearly invisible in 1.8). */
    private static final int SEE_THROUGH = 0x20FFFFFF, SEE_THROUGH_LATEST = 0x7FFFFFFF;
    /** The latest versions' default text background: (int) (0.25f * 255f) << 24. */
    private static final int BG_LATEST = 0x3F000000;

    public static void render(EntityPlayer entity, double x, double y, double z) {
        if (!canRender(entity)) return;
        Minecraft mc = Minecraft.getMinecraft();
        RenderManager rm = mc.getRenderManager();
        double distSq = entity == rm.livingPlayer ? 0 : entity.getDistanceSqToEntity(rm.livingPlayer);
        boolean sneaking = entity.isSneaking();
        float range = sneaking ? 32f : 64f;
        if (distSq >= range * range) return;

        double baseY = y - (entity.isChild() ? entity.height / 2.0 : 0.0);
        Tag tag = tag(entity);
        String name = tag.name;

        boolean icon = Modules.tagFzIcon.get() && (entity == mc.thePlayer || dev.fzkc.fzhud.integration.FzUsers.uses(entity.getUniqueID()));
        // 1.8 drops the below-name line while sneaking, the latest versions keep it (drawn the sneaking way)
        if (sneaking && !latest()) {
            label(entity, name, x, baseY, z, true, icon);
            return;
        }
        float lift = 0f;
        if (distSq < 100.0) {
            Scoreboard sb = entity.getWorldScoreboard();
            ScoreObjective below = sb.getObjectiveInDisplaySlot(2);
            if (below != null) {
                if (tag.belowTick != tag.tick || tag.belowObjective != below) {
                    Score score = sb.getValueFromObjective(entity.getName(), below);
                    tag.below = score.getScorePoints() + " " + below.getDisplayName();
                    tag.belowTick = tag.tick;
                    tag.belowObjective = below;
                }
                label(entity, tag.below, x, baseY, z, sneaking, false);
                lift = lineStep();
            }
        }
        label(entity, name, x, baseY + lift, z, sneaking, icon);
    }

    /** One line's height above the one below it in 1.8 and the custom look (9 * 1.15 * 0.02666667), in blocks. */
    public static final float LINE = 0.276f;
    /** The same in the latest versions (9 * 1.15 * 0.025). */
    public static final float LINE_LATEST = 9f * 1.15f * 0.025f;

    /**
     * One line's height above the one below it (below-name score, name, levelhead line) as drawn now: the latest
     * look's when FzClient draws the nametags in that look, else 1.8's (also the vanilla tags while Nametags is OFF).
     */
    public static float lineStep() {
        return Modules.nametags.enabled && latest() ? LINE_LATEST : LINE;
    }

    /** How far the name is lifted over the below-name score line (0 when that line is not drawn). */
    public static float belowLift(EntityPlayer entity, double distSq) {
        return distSq < 100.0 && entity.getWorldScoreboard().getObjectiveInDisplaySlot(2) != null ? lineStep() : 0f;
    }

    /** An extra line in the nametag's current look (Levelhead); y is the entity's render y plus the line's offset. */
    public static void line(EntityPlayer entity, String text, double x, double y, double z) {
        label(entity, text, x, y, z, false, false);
    }

    /** Background and border, in the style picked in the settings (chroma works for both colours). */
    private static void drawBackground(EntityPlayer entity, int half) {
        int rgb = Modules.tagBgColor.get() & 0xFFFFFF;
        if (Modules.tagBgMode.get() == 1) {   // the scoreboard team colour (none: the colour picked)
            int tc = dev.fzkc.fzhud.util.TeamRgb.of(entity);
            if (tc >= 0) rgb = dev.fzkc.fzhud.util.TeamRgb.bright(tc, Modules.tagTeamBright.get());
        }
        int bg = (Math.round(Modules.tagOpacity.get() * 2.55f) << 24) | rgb;
        float r = Modules.tagRadius.get();
        float x, y, w, h;
        if (r > 0.01f) { x = -half - 3; y = -2; w = half * 2 + 6; h = 11; }
        else { x = -half - 1; y = -1; w = half * 2 + 2; h = 9; }
        if (!Modules.tagBorder.get()) {
            if (r > 0.01f) R.rounded(x, y, w, h, r, bg);
            else R.rect(x, y, w, h, bg);
            return;
        }
        int b = (Math.round(Modules.tagBorderAlpha.get() * 255f) << 24) | (Modules.tagBorderColor.get() & 0xFFFFFF);
        float t = Modules.tagBorderWidth.get() * 0.5f;
        if (r > 0.01f) {
            R.roundedWithOutline(x, y, w, h, r, bg, Modules.tagBorderWidth.get(), b);
        } else {
            // background and the four border strips in one draw
            R.batchBegin();
            R.batchRect(x, y, w, h, bg);
            R.batchRect(x - t, y - t, w + t * 2, t, b);
            R.batchRect(x - t, y + h, w + t * 2, t, b);
            R.batchRect(x - t, y, t, h, b);
            R.batchRect(x + w, y, t, h, b);
            R.batchEnd();
        }
    }

    /** FzClient badge (dev.fzkc.fzhud.util.Badge) in front of FzClient users' names. */
    private static final float ICON_H = 8f, ICON_W = ICON_H, ICON_GAP = 2f;

    private static void label(final EntityPlayer entity, final String text, final double x, final double y, final double z, final boolean sneaking, final boolean icon) {
        // with a shader pack: drawn when the pack is done, else the background and the colours are wrong
        if (WorldLabels.later(() -> label(entity, text, x, y, z, sneaking, icon))) return;
        Minecraft mc = Minecraft.getMinecraft();
        RenderManager rm = mc.getRenderManager();
        FontRenderer fr = mc.fontRendererObj;
        boolean latest = latest();
        float scale = latest ? SCALE_LATEST : SCALE;
        int textW = R.measure(text);
        float extra = icon ? ICON_W + ICON_GAP : 0f;
        int half = (int) ((textW + extra) / 2f);
        int tx = -half + Math.round(extra); // text starts after the icon

        GlStateManager.pushMatrix();
        GlStateManager.translate((float) x, (float) y + entity.height + 0.5f, (float) z);
        GL11.glNormal3f(0f, 1f, 0f);
        GlStateManager.rotate(-rm.playerViewY, 0f, 1f, 0f);
        // in front-facing third person (F5 twice) the pitch has to be mirrored, like later vanilla versions do
        GlStateManager.rotate(rm.playerViewX * (mc.gameSettings.thirdPersonView == 2 ? -1f : 1f), 1f, 0f, 0f);
        GlStateManager.scale(-scale, -scale, scale);
        // sneaking: 0.25 blocks lower (the 1.8 body crouches that much) in both looks
        if (sneaking) GlStateManager.translate(0f, latest ? 10f : 9.374999f, 0f);
        GlStateManager.disableLighting();
        GlStateManager.depthMask(false);
        if (!sneaking) WorldLabels.seeThrough();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);

        boolean shadow;
        int seeThrough;
        if (latest) {
            // square, 1 pixel around: from 1 left of the start to the end of the text, 1 above to 9 below
            R.rect(-half - 1, -1, tx + textW + half + 1, 10, BG_LATEST);
            shadow = false;
            seeThrough = SEE_THROUGH_LATEST;
        } else {
            drawBackground(entity, half);
            shadow = Modules.tagShadow.get();
            seeThrough = SEE_THROUGH;
        }

        GlStateManager.enableTexture2D();
        if (sneaking) {
            GlStateManager.depthMask(true);
            fr.drawString(text, tx, 0, seeThrough, false);
        } else {
            // see-through pass, then the normal pass on top
            fr.drawString(text, tx, 0, seeThrough, false);
            WorldLabels.depthTested();
            GlStateManager.depthMask(true);
            fr.drawString(text, tx, 0, 0xFFFFFFFF, shadow);
        }
        if (icon) {
            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            GlStateManager.color(1f, 1f, 1f, 1f);
            GlStateManager.pushMatrix();
            GlStateManager.translate(-half, (8f - ICON_H) / 2f - 0.5f, 0f);
            dev.fzkc.fzhud.util.Badge.draw(ICON_H);
            GlStateManager.popMatrix();
        }
        GlStateManager.enableLighting();
        GlStateManager.disableBlend();
        GlStateManager.color(1f, 1f, 1f, 1f);
        GlStateManager.popMatrix();
    }
}
