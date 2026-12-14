package dev.fzkc.fzhud.billiards.client;

import dev.fzkc.fzhud.billiards.game.BilliardGame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Vec3;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * The table, balls, cue and aim dots, drawn in the world after it (the original look, unchanged). Everything is
 * one batch of flat-shaded quads on a white texture; the light comes from shade() so the table looks the same with
 * any light setting, only dimmed by the light where it stands.
 * Ported from FBW Nametag Overlay 1.77 by Fuzuki_flan17 (the same author).
 */
public final class BilliardRenderer {
    private BilliardRenderer() {}

    private static final int FELT = 0x1E7A3C;
    private static final int WOOD = 0x5A361C;
    private static final int WOOD_DARK = 0x3B2312;
    private static final int POCKET = 0x0A0A0A;
    private static final Map<Integer, Quat> ROTATION = new HashMap<Integer, Quat>();
    private static final Map<Integer, Quat> PREV_ROTATION = new HashMap<Integer, Quat>();
    private static WorldRenderer wr;
    private static double ox, oy, oz;
    private static float brightness = 1.0f;
    private static final double STICK_TILT = Math.toRadians(6.0);
    private static ResourceLocation white;
    /** Frames the table was drawn (dev checks). */
    public static int drawn;

    static void resetRotations() {
        ROTATION.clear();
        PREV_ROTATION.clear();
    }

    /** Rolls each ball by the distance it moved this tick (only for the look). */
    static void updateRotations(BilliardGame game) {
        for (BilliardGame.Ball b : game.getBalls()) {
            Quat rot = ROTATION.get(b.number);
            if (rot == null) ROTATION.put(b.number, rot = new Quat());
            Quat prev = PREV_ROTATION.get(b.number);
            if (prev == null) PREV_ROTATION.put(b.number, prev = new Quat());
            prev.set(rot);
            double dx = b.x - b.prevX;
            double dz = b.z - b.prevZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist <= 1.0E-5) continue;
            rot.premul(Quat.axisAngle(dist / BilliardGame.R, dz / dist, 0.0, -dx / dist));
            rot.normalize();
        }
    }

    public static void onRenderWorld(float partialTick) {
        BilliardGame game = BilliardSession.game;
        Minecraft mc = Minecraft.getMinecraft();
        if (game == null || mc.theWorld == null || !BilliardGate.allowed()) return;
        drawn++;
        RenderManager rm = mc.getRenderManager();
        ox = BilliardSession.originX - rm.viewerPosX;
        oy = BilliardSession.originY - rm.viewerPosY;
        oz = BilliardSession.originZ - rm.viewerPosZ;
        BlockPos pos = new BlockPos(BilliardSession.worldX(3.0), BilliardSession.originY + 0.5, BilliardSession.worldZ(1.5));
        brightness = Math.max(0.12f, mc.theWorld.getLightBrightness(pos));
        GlStateManager.pushMatrix();
        GlStateManager.enableTexture2D();
        mc.getTextureManager().bindTexture(whiteTexture(mc));
        float lastX = OpenGlHelper.lastBrightnessX;
        float lastY = OpenGlHelper.lastBrightnessY;
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        GlStateManager.enableDepth();
        GlStateManager.disableBlend();
        GlStateManager.shadeModel(7425);
        GlStateManager.color(1f, 1f, 1f, 1f);
        Tessellator tess = Tessellator.getInstance();
        wr = tess.getWorldRenderer();
        wr.begin(7, DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        drawTable();
        for (BilliardGame.Ball b : game.getBalls()) {
            double x = b.prevX + (b.x - b.prevX) * partialTick;
            double z = b.prevZ + (b.z - b.prevZ) * partialTick;
            Quat rot = ROTATION.get(b.number);
            if (rot == null) rot = new Quat();
            Quat prev = PREV_ROTATION.get(b.number);
            if (prev == null) prev = rot;
            drawBall(x, BilliardGame.R, z, Quat.slerp(prev, rot, partialTick), b.number);
        }
        drawAimGuide(game, mc, partialTick);
        drawCueStick(game, mc, partialTick);
        drawGhostCueBall(game, mc, partialTick);
        tess.draw();
        wr = null;
        GlStateManager.shadeModel(7424);
        GlStateManager.enableCull();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lastX, lastY);
        GlStateManager.popMatrix();
    }

    private static void drawCueStick(BilliardGame game, Minecraft mc, float partialTick) {
        double dirX, dirZ, tipX, tipZ, gap;
        BilliardGame.Ball cue = game.getCueBall();
        double[] aim = currentAim(mc, partialTick);
        if (aim != null && cue != null) {
            dirX = aim[0];
            dirZ = aim[1];
            tipX = cue.x;
            tipZ = cue.z;
            gap = 0.04 + aim[2] * 0.4;
        } else if (BilliardSession.strikeAge >= 0) {
            float age = BilliardSession.strikeAge + partialTick;
            if (age > 8.0f) return;
            dirX = BilliardSession.strikeDirX;
            dirZ = BilliardSession.strikeDirZ;
            tipX = BilliardSession.strikeX;
            tipZ = BilliardSession.strikeZ;
            gap = 0.04 - 0.16 * Math.min(1.0, age / 3.0);
        } else {
            return;
        }
        double r = BilliardGame.R;
        double ax = tipX - dirX * (r + gap);
        double ay = r;
        double az = tipZ - dirZ * (r + gap);
        double backX = -dirX * Math.cos(STICK_TILT);
        double backY = Math.sin(STICK_TILT);
        double backZ = -dirZ * Math.cos(STICK_TILT);
        double length = 1.5;
        // the butt in the shooter's hands when they stand behind the ball (else a stick on its own, slightly raised)
        EntityPlayer shooter = aim != null && cue != null ? BilliardSession.shooter() : null;
        if (shooter != null) {
            double px = shooter.prevPosX + (shooter.posX - shooter.prevPosX) * partialTick + dirX * 0.45 - BilliardSession.originX;
            double py = shooter.prevPosY + (shooter.posY - shooter.prevPosY) * partialTick + 1.0 - BilliardSession.originY;
            double pz = shooter.prevPosZ + (shooter.posZ - shooter.prevPosZ) * partialTick + dirZ * 0.45 - BilliardSession.originZ;
            double hx = px - ax;
            double hy = py - r;
            double hz = pz - az;
            double flat = Math.sqrt(hx * hx + hz * hz);
            double reach = Math.sqrt(hx * hx + hy * hy + hz * hz);
            if (flat > 0.3 && reach < 3.2 && hx * dirX + hz * dirZ < -0.2 && hy > -0.3) {
                backX = hx / reach;
                backY = Math.max(0.0, hy) / reach;
                backZ = hz / reach;
                double bl = Math.sqrt(backX * backX + backY * backY + backZ * backZ);
                backX /= bl;
                backY /= bl;
                backZ /= bl;
                boolean firstPerson = shooter == mc.thePlayer && mc.gameSettings.thirdPersonView == 0;
                length = reach + (firstPerson ? 0.0 : 0.35);
            }
        }
        double[][] parts = {{0.0, 0.03, 0.011, 0.012, 0xF2F2F2}, {0.03, 0.95, 0.012, 0.018, 0xD9B47C}, {0.95, 1.35, 0.018, 0.022, 0x2B1A10}, {1.35, 1.5, 0.022, 0.024, 0x6B3F1F}};
        for (double[] part : parts) {
            double s0 = part[0] * length / 1.5;
            double s1 = part[1] * length / 1.5;
            prism(ax + backX * s0, ay + backY * s0, az + backZ * s0, ax + backX * s1, ay + backY * s1, az + backZ * s1, part[2], part[3], (int) part[4]);
        }
    }

    /** An 8-sided tapered rod from a to b (radius r0 at a, r1 at b). */
    private static void prism(double ax, double ay, double az, double bx, double by, double bz, double r0, double r1, int color) {
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= len;
        dy /= len;
        dz /= len;
        // u: across the rod in the horizontal plane; v = d x u
        double ux = dz, uy = 0.0, uz = -dx;
        double ul = Math.sqrt(ux * ux + uz * uz);
        if (ul < 1.0E-6) {
            ux = 1.0;
            uz = 0.0;
        } else {
            ux /= ul;
            uz /= ul;
        }
        double vx = dy * uz - dz * uy;
        double vy = dz * ux - dx * uz;
        double vz = dx * uy - dy * ux;
        int sides = 8;
        for (int i = 0; i < sides; ++i) {
            double t0 = Math.PI * 2 * i / sides;
            double t1 = Math.PI * 2 * (i + 1) / sides;
            double tm = (t0 + t1) / 2.0;
            double o0x = ux * Math.cos(t0) + vx * Math.sin(t0);
            double o0y = uy * Math.cos(t0) + vy * Math.sin(t0);
            double o0z = uz * Math.cos(t0) + vz * Math.sin(t0);
            double o1x = ux * Math.cos(t1) + vx * Math.sin(t1);
            double o1y = uy * Math.cos(t1) + vy * Math.sin(t1);
            double o1z = uz * Math.cos(t1) + vz * Math.sin(t1);
            double nx = ux * Math.cos(tm) + vx * Math.sin(tm);
            double ny = uy * Math.cos(tm) + vy * Math.sin(tm);
            double nz = uz * Math.cos(tm) + vz * Math.sin(tm);
            quad(ax + o0x * r0, ay + o0y * r0, az + o0z * r0, ax + o1x * r0, ay + o1y * r0, az + o1z * r0,
                    bx + o1x * r1, by + o1y * r1, bz + o1z * r1, bx + o0x * r1, by + o0y * r1, bz + o0z * r1, nx, ny, nz, color);
        }
    }

    /** My aim while charging, else the CPU's or the other player's. {dirX, dirZ, power} or null. */
    private static double[] currentAim(Minecraft mc, float partialTick) {
        if (BilliardInput.isCharging() && mc.thePlayer != null) {
            Vec3 look = mc.thePlayer.getLook(partialTick);
            double len = Math.sqrt(look.xCoord * look.xCoord + look.zCoord * look.zCoord);
            return len < 0.001 ? null : new double[]{look.xCoord / len, look.zCoord / len, BilliardInput.power()};
        }
        return BilliardSession.remoteAim(partialTick);
    }

    private static void drawAimGuide(BilliardGame game, Minecraft mc, float partialTick) {
        BilliardGame.Ball cue = game.getCueBall();
        double[] aim = currentAim(mc, partialTick);
        if (aim == null || cue == null) return;
        double dx = aim[0];
        double dz = aim[1];
        double s = 0.012;
        for (int i = 1; i <= 16; ++i) {
            double d = 0.1 + i * 0.12;
            double px = cue.x + dx * d;
            double pz = cue.z + dz * d;
            if (px < 0.0 || px > 6.0 || pz < 0.0 || pz > 3.0) break;
            quad(px - s, 0.004, pz - s, px - s, 0.004, pz + s, px + s, 0.004, pz + s, px + s, 0.004, pz - s, 0.0, 1.0, 0.0, 0xFFFFFF);
        }
    }

    private static void drawGhostCueBall(BilliardGame game, Minecraft mc, float partialTick) {
        if (mc.thePlayer == null || !BilliardSession.canPlace()) return;
        double[] p = BilliardInput.lookPointOnTable(mc.thePlayer, partialTick);
        if (p == null) return;
        boolean ok = game.isValidCuePlace(p[0], p[1]);
        drawBallColored(p[0], BilliardGame.R, p[1], ok ? 0xE8F5E8 : 0xD03030);
    }

    private static void drawTable() {
        double L = BilliardGame.LENGTH;
        double W = BilliardGame.WIDTH;
        double cp = BilliardGame.CORNER_POCKET;
        double sp = BilliardGame.SIDE_POCKET;
        box(0.0, -0.05, 0.0, L, 0.0, W, FELT);
        box(-0.22, -0.25, -0.22, L + 0.22, -0.05, W + 0.22, WOOD_DARK);
        box(cp, -0.05, -0.22, L / 2.0 - sp, 0.14, 0.0, WOOD);
        box(L / 2.0 + sp, -0.05, -0.22, L - cp, 0.14, 0.0, WOOD);
        box(cp, -0.05, W, L / 2.0 - sp, 0.14, W + 0.22, WOOD);
        box(L / 2.0 + sp, -0.05, W, L - cp, 0.14, W + 0.22, WOOD);
        box(-0.22, -0.05, cp, 0.0, 0.14, W - cp, WOOD);
        box(L, -0.05, cp, L + 0.22, 0.14, W - cp, WOOD);
        for (double[] p : BilliardGame.POCKETS) disc(p[0], 0.003, p[1], p[2] + 0.02, POCKET);
        double floor = -0.9;
        double[][] legs = {{-0.22, -0.22}, {L + 0.22 - 0.18, -0.22}, {-0.22, W + 0.22 - 0.18}, {L + 0.22 - 0.18, W + 0.22 - 0.18}};
        for (double[] leg : legs) box(leg[0], floor, leg[1], leg[0] + 0.18, -0.25, leg[1] + 0.18, WOOD_DARK);
    }

    private static void box(double a, double b, double c, double d, double e, double f, int color) {
        quad(a, e, c, a, e, f, d, e, f, d, e, c, 0.0, 1.0, 0.0, color);
        quad(a, b, c, d, b, c, d, b, f, a, b, f, 0.0, -1.0, 0.0, color);
        quad(a, b, c, a, e, c, d, e, c, d, b, c, 0.0, 0.0, -1.0, color);
        quad(a, b, f, d, b, f, d, e, f, a, e, f, 0.0, 0.0, 1.0, color);
        quad(a, b, c, a, b, f, a, e, f, a, e, c, -1.0, 0.0, 0.0, color);
        quad(d, b, c, d, e, c, d, e, f, d, b, f, 1.0, 0.0, 0.0, color);
    }

    private static void disc(double cx, double y, double cz, double r, int color) {
        int n = 16;
        for (int i = 0; i < n; ++i) {
            double a0 = Math.PI * 2 * i / n;
            double a1 = Math.PI * 2 * (i + 1) / n;
            quad(cx, y, cz, cx + Math.cos(a0) * r, y, cz + Math.sin(a0) * r, cx + Math.cos(a1) * r, y, cz + Math.sin(a1) * r, cx, y, cz, 0.0, 1.0, 0.0, color);
        }
    }

    private static void quad(double x1, double y1, double z1, double x2, double y2, double z2, double x3, double y3, double z3,
                             double x4, double y4, double z4, double nx, double ny, double nz, int color) {
        int c = shade(color, nx, ny, nz);
        vertex(x1, y1, z1, c, nx, ny, nz);
        vertex(x2, y2, z2, c, nx, ny, nz);
        vertex(x3, y3, z3, c, nx, ny, nz);
        vertex(x4, y4, z4, c, nx, ny, nz);
    }

    private static void vertex(double x, double y, double z, int color, double nx, double ny, double nz) {
        wr.pos(ox + x, oy + y, oz + z).tex(0.5, 0.5).color(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255)
                .normal((float) nx, (float) ny, (float) nz).endVertex();
    }

    private static ResourceLocation whiteTexture(Minecraft mc) {
        if (white == null) {
            DynamicTexture tex = new DynamicTexture(16, 16);
            Arrays.fill(tex.getTextureData(), -1);
            tex.updateDynamicTexture();
            white = mc.getTextureManager().getDynamicTextureLocation("fzclient_billiards_white", tex);
        }
        return white;
    }

    private static int shade(int color, double nx, double ny, double nz) {
        double l1 = Math.max(0.0, nx * 0.16 + ny * 0.97 + nz * -0.16);
        double l2 = Math.max(0.0, nx * -0.16 + ny * 0.97 + nz * 0.16);
        double f = Math.min(1.0, 0.45 + 0.6 * Math.max(l1, l2) + 0.15 * Math.abs(nz)) * brightness;
        int r = (int) ((color >> 16 & 0xFF) * f);
        int g = (int) ((color >> 8 & 0xFF) * f);
        int b = (int) ((color & 0xFF) * f);
        return r << 16 | g << 8 | b;
    }

    private static void drawBall(double cx, double cy, double cz, Quat rot, int number) {
        double r = BilliardGame.R;
        double[] n = new double[3];
        for (int i = 0; i < 10; ++i) {
            double lat0 = Math.PI * i / 10.0 - Math.PI / 2;
            double lat1 = Math.PI * (i + 1) / 10.0 - Math.PI / 2;
            for (int j = 0; j < 16; ++j) {
                double lon0 = Math.PI * 2 * j / 16.0;
                double lon1 = Math.PI * 2 * (j + 1) / 16.0;
                int color = ballColorAt(number, (lat0 + lat1) / 2.0, (lon0 + lon1) / 2.0);
                sphereVertex(cx, cy, cz, r, lat0, lon0, rot, color, n);
                sphereVertex(cx, cy, cz, r, lat1, lon0, rot, color, n);
                sphereVertex(cx, cy, cz, r, lat1, lon1, rot, color, n);
                sphereVertex(cx, cy, cz, r, lat0, lon1, rot, color, n);
            }
        }
    }

    private static void drawBallColored(double cx, double cy, double cz, int color) {
        double r = BilliardGame.R;
        double[] n = new double[3];
        Quat id = new Quat();
        for (int i = 0; i < 10; ++i) {
            double lat0 = Math.PI * i / 10.0 - Math.PI / 2;
            double lat1 = Math.PI * (i + 1) / 10.0 - Math.PI / 2;
            for (int j = 0; j < 16; ++j) {
                double lon0 = Math.PI * 2 * j / 16.0;
                double lon1 = Math.PI * 2 * (j + 1) / 16.0;
                sphereVertex(cx, cy, cz, r, lat0, lon0, id, color, n);
                sphereVertex(cx, cy, cz, r, lat1, lon0, id, color, n);
                sphereVertex(cx, cy, cz, r, lat1, lon1, id, color, n);
                sphereVertex(cx, cy, cz, r, lat0, lon1, id, color, n);
            }
        }
    }

    private static void sphereVertex(double cx, double cy, double cz, double r, double lat, double lon, Quat rot, int color, double[] n) {
        n[0] = Math.cos(lat) * Math.cos(lon);
        n[1] = Math.sin(lat);
        n[2] = Math.cos(lat) * Math.sin(lon);
        rot.rotate(n);
        vertex(cx + n[0] * r, cy + n[1] * r, cz + n[2] * r, shade(color, n[0], n[1], n[2]), n[0], n[1], n[2]);
    }

    /** The ball's colour (the HUD's ball row uses it too). */
    public static int baseColor(int number) {
        switch (number) {
            case 0: return 0xF4F1E6;
            case 1: case 9: return 0xF2C40F;
            case 2: case 10: return 0x1E4FD6;
            case 3: case 11: return 0xD3262B;
            case 4: case 12: return 0x6B2D92;
            case 5: case 13: return 0xF07912;
            case 6: case 14: return 0x16803A;
            case 7: case 15: return 0x7A1F1F;
            case 8: return 0x141414;
            default: return 0xFFFFFF;
        }
    }

    private static int ballColorAt(int number, double lat, double lon) {
        double fromFront = Math.min(lon, Math.PI * 2 - lon);
        boolean spot = Math.abs(lat) < 0.4 && (fromFront < 0.4 || Math.abs(lon - Math.PI) < 0.4);
        if (number == 0) return spot ? 0xC0302A : baseColor(0);
        if (spot) return 0xF4F1E6;
        if (BilliardGame.isStripe(number) && Math.abs(lat) > 0.55) return 0xF4F1E6;
        return baseColor(number);
    }

    static final class Quat {
        double w = 1.0, x, y, z;

        static Quat axisAngle(double angle, double ax, double ay, double az) {
            Quat q = new Quat();
            double s = Math.sin(angle / 2.0);
            q.w = Math.cos(angle / 2.0);
            q.x = ax * s;
            q.y = ay * s;
            q.z = az * s;
            return q;
        }

        void set(Quat o) {
            w = o.w;
            x = o.x;
            y = o.y;
            z = o.z;
        }

        void premul(Quat q) {
            double nw = q.w * w - q.x * x - q.y * y - q.z * z;
            double nx = q.w * x + q.x * w + q.y * z - q.z * y;
            double ny = q.w * y - q.x * z + q.y * w + q.z * x;
            double nz = q.w * z + q.x * y - q.y * x + q.z * w;
            w = nw;
            x = nx;
            y = ny;
            z = nz;
        }

        void normalize() {
            double l = Math.sqrt(w * w + x * x + y * y + z * z);
            if (l < 1.0E-12) {
                w = 1.0;
                x = y = z = 0.0;
                return;
            }
            w /= l;
            x /= l;
            y /= l;
            z /= l;
        }

        static Quat slerp(Quat a, Quat b, double t) {
            double dot = a.w * b.w + a.x * b.x + a.y * b.y + a.z * b.z;
            double bw = b.w, bx = b.x, by = b.y, bz = b.z;
            if (dot < 0.0) {
                dot = -dot;
                bw = -bw;
                bx = -bx;
                by = -by;
                bz = -bz;
            }
            double s0, s1;
            if (dot > 0.9995) {
                s0 = 1.0 - t;
                s1 = t;
            } else {
                double th = Math.acos(dot);
                double sin = Math.sin(th);
                s0 = Math.sin((1.0 - t) * th) / sin;
                s1 = Math.sin(t * th) / sin;
            }
            Quat q = new Quat();
            q.w = s0 * a.w + s1 * bw;
            q.x = s0 * a.x + s1 * bx;
            q.y = s0 * a.y + s1 * by;
            q.z = s0 * a.z + s1 * bz;
            q.normalize();
            return q;
        }

        void rotate(double[] v) {
            double tx = 2.0 * (y * v[2] - z * v[1]);
            double ty = 2.0 * (z * v[0] - x * v[2]);
            double tz = 2.0 * (x * v[1] - y * v[0]);
            double rx = v[0] + w * tx + (y * tz - z * ty);
            double ry = v[1] + w * ty + (z * tx - x * tz);
            double rz = v[2] + w * tz + (x * ty - y * tx);
            v[0] = rx;
            v[1] = ry;
            v[2] = rz;
        }
    }
}
