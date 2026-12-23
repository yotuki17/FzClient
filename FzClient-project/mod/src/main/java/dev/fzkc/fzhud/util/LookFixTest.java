package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.feature.Performance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.monster.EntityGhast;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockPos;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dev check (-Dfzclient.uitest=lookfix): cases where a shortcut of FzClient once looked different from the game. Texts of
 * several lines with a colour, OptiFine's Custom Colors switch, your own name over the picture in the inventory,
 * holograms seen as a spectator, and big things partly behind a wall.
 */
public final class LookFixTest {
    private LookFixTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("lookfix " + (ok ? "PASS " : "FAIL ") + what);
    }

    /** Part of the last frame (or of the one being drawn), in pixels from the lower left corner. */
    private static int[] pixels(Minecraft mc, int x, int y, int w, int h) {
        if (OpenGlHelper.isFramebufferEnabled()) mc.getFramebuffer().bindFramebuffer(false);
        IntBuffer b = BufferUtils.createIntBuffer(w * h);
        GL11.glReadPixels(x, y, w, h, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, b);
        int[] px = new int[w * h];
        b.get(px);
        for (int i = 0; i < px.length; i++) px[i] &= 0xFFFFFF;
        return px;
    }

    private static int differ(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) n++;
        return n;
    }

    /** The same, but without the slow change of the daylight (a step of 1 in 255 now and then). */
    private static int seen(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            for (int s = 0; s <= 16; s += 8) {
                if (Math.abs((a[i] >> s & 255) - (b[i] >> s & 255)) <= 2) continue;
                n++;
                break;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ texts

    private static boolean texts;
    private static final List<int[]> FRAMES = new ArrayList<int[]>();

    public static final class Hud {
        @SubscribeEvent
        public void draw(RenderGameOverlayEvent.Post e) {
            if (e.type != RenderGameOverlayEvent.ElementType.ALL) return;
            Minecraft mc = Minecraft.getMinecraft();
            if (before != null && still < 0) {   // the first frame after the switch
                still = handedOut(mc.fontRendererObj, before);
            }
            if (!texts || FRAMES.size() > 12) return;
            boolean own = FRAMES.size() == 12;   // the last one: the game's own way
            if (own) Modules.optFont.value = false;
            int s = e.resolution.getScaleFactor();
            Gui.drawRect(2, 100, 122, 160, 0xFF000000);
            mc.fontRendererObj.drawSplitString("\u00a74Title\u00a7r\nbody of the text", 5, 105, 110, 0xFFFFFF);
            // the game's shadow leaves bold on for the text itself; without a shadow the same text is not bold at the start
            mc.fontRendererObj.drawString("plain \u00a7lbold", 5f, 130f, 0xFFFFFF, true);
            mc.fontRendererObj.drawString("plain \u00a7lbold", 5f, 145f, 0xFFFFFF, false);
            if (own) Modules.optFont.value = true;
            FRAMES.add(pixels(mc, 2 * s, mc.displayHeight - 160 * s, 120 * s, 60 * s));
        }
    }

    /** What the game's font keeps its texts in (one for the screen, one for a shader pack's world). */
    private static List<FontCache> caches(FontRenderer font) {
        List<FontCache> all = new ArrayList<FontCache>();
        try {
            for (Field f : FontRenderer.class.getDeclaredFields()) {
                if (f.getType() != FontCache.class) continue;
                f.setAccessible(true);
                all.add((FontCache) f.get(font));
            }
        } catch (Exception e) {
            LOG.error("lookfix", e);
        }
        return all;
    }

    /** Kept texts of the game's font that are recorded. */
    private static Set<Object> recorded(FontRenderer font) {
        Set<Object> all = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        try {
            Field map = FontCache.class.getDeclaredField("map");
            map.setAccessible(true);
            for (FontCache c : caches(font)) {
                for (Object head : ((Map<?, ?>) map.get(c)).values()) if (((FontCache.Entry) head).list != 0) all.add(head);
            }
        } catch (Exception e) {
            LOG.error("lookfix", e);
        }
        return all;
    }

    /** How many of these would still be drawn when their text is asked for. */
    private static int handedOut(FontRenderer font, Set<Object> texts) {
        int n = 0;
        for (FontCache c : caches(font)) {
            for (Object o : texts) {
                FontCache.Entry e = (FontCache.Entry) o;
                if (c.find(e.text, e.shadow, e.unicode, e.style, e.r, e.g, e.b, e.a) == e) n++;
            }
        }
        return n;
    }

    private static Set<Object> before;
    private static int still = -1;

    // ------------------------------------------------------------------ steps

    private static EntityArmorStand stand;
    private static int[] with, without, none;
    private static Field custom;

    private static Vec3 ahead(Minecraft mc, double blocks) {
        double yaw = Math.toRadians(mc.thePlayer.rotationYaw);
        return new Vec3(mc.thePlayer.posX - Math.sin(yaw) * blocks, mc.thePlayer.posY, mc.thePlayer.posZ + Math.cos(yaw) * blocks);
    }

    private static void mode(Minecraft mc, WorldSettings.GameType type) {
        mc.getIntegratedServer().addScheduledTask(() -> {
            for (EntityPlayerMP p : mc.getIntegratedServer().getConfigurationManager().playerEntityList) p.setGameType(type);
        });
    }

    private static int[] middle(Minecraft mc) {
        int w = mc.displayWidth / 5, h = mc.displayHeight / 2;
        return pixels(mc, (mc.displayWidth - w) / 2, mc.displayHeight / 6, w, h);
    }

    public static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("lookfix", t);
            check("no error at tick " + w + ": " + t, false);
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        switch (w) {
            case 40:
                MinecraftForge.EVENT_BUS.register(new Hud());
                Modules.optimize.enabled = true;
                Modules.optFont.value = true;
                Modules.optHolograms.value = true;
                mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = 0f;
                mc.gameSettings.clouds = 0;   // (they move)
                break;
            case 60: texts = true; break;
            case 85: {
                texts = false;
                boolean same = FRAMES.size() == 13;
                int[] own = FRAMES.get(FRAMES.size() - 1);
                StringBuilder apart = new StringBuilder();
                for (int[] f : FRAMES) {
                    same &= Arrays.equals(f, own);
                    apart.append(' ').append(differ(f, own));
                }
                int lit = 0;
                for (int p : own) if (p != 0) lit++;
                check("a text of two lines, and one that ends in bold with and without a shadow: 12 frames like the game's own (" + lit + " letter pixels, differing:" + apart + ")", same && lit > 200);
                try {
                    custom = GameSettings.class.getField("ofCustomColors");
                } catch (NoSuchFieldException noOptiFine) {
                    break;
                }
                custom.setBoolean(mc.gameSettings, !custom.getBoolean(mc.gameSettings));
                before = recorded(mc.fontRendererObj);
                check("they are drawn from what is kept until then", before.size() > 0 && handedOut(mc.fontRendererObj, before) == before.size());
                break;
            }
            case 95:
                if (custom == null) break;
                check("Custom Colors switched: none of the " + before.size() + " recorded texts is used any more (" + still + ")", before.size() > 0 && still == 0);
                custom.setBoolean(mc.gameSettings, !custom.getBoolean(mc.gameSettings));
                break;
            case 156:
                Modules.nametags.enabled = true;
                Modules.tagSelf.value = true;
                mc.gameSettings.thirdPersonView = 1;
                mode(mc, WorldSettings.GameType.SURVIVAL);   // (the creative inventory opens on another page)
                break;
            case 181: DevTest.shot(mc, "lookfix_f5"); break;
            case 182: mc.displayGuiScreen(new GuiInventory(mc.thePlayer)); break;
            case 206: DevTest.shot(mc, "lookfix_inventory"); break;
            case 100:
                mode(mc, WorldSettings.GameType.SPECTATOR);
                Vec3 at = ahead(mc, 3);
                stand = new EntityArmorStand(mc.theWorld, at.xCoord, at.yCoord, at.zCoord);
                stand.setInvisible(true);
                stand.setCustomNameTag("\u00a7bHologram");
                stand.setAlwaysRenderNameTag(true);
                mc.theWorld.addEntityToWorld(-9001, stand);
                break;
            case 134:
                check("a spectator now", mc.thePlayer.isSpectator());
                with = middle(mc);
                DevTest.shot(mc, "lookfix_spectator");
                Modules.optHolograms.value = false;
                break;
            case 139:
                without = middle(mc);
                Modules.optHolograms.value = true;
                mc.theWorld.removeEntityFromWorld(-9001);
                break;
            case 144: {
                none = middle(mc);
                int a = seen(with, without), b = seen(without, none);
                // (a shader pack's picture is never twice the same: look at the screenshot then)
                check("a hologram seen as a spectator: " + a + " pixels differ from the game's look, its body has " + b, b > 1000 && (a < b / 20 || OptiFineInfo.isShaders()));
                break;
            }
            case 149: walls(mc); break;
            case 210:
                LOG.info("lookfix done fails=" + fails);
                mc.shutdown();
                break;
            default:
        }
    }

    private static void walls(Minecraft mc) throws Exception {
        World world = mc.theWorld;
        Vec3 eye = new Vec3(mc.thePlayer.posX, mc.thePlayer.posY + mc.thePlayer.getEyeHeight(), mc.thePlayer.posZ);
        BlockPos foot = new BlockPos(ahead(mc, 6));
        for (int y = -6; y <= 12; y++) world.setBlockState(foot.up(y), Blocks.stone.getDefaultState());
        // exactly behind the pillar, seen from the eye
        double dx = foot.getX() + .5 - eye.xCoord, dz = foot.getZ() + .5 - eye.zCoord, n = Math.sqrt(dx * dx + dz * dz);
        Method occluded = Performance.class.getDeclaredMethod("occluded", World.class, Vec3.class, Entity.class);
        Method named = Performance.class.getDeclaredMethod("named", Entity.class);
        occluded.setAccessible(true);
        named.setAccessible(true);
        Entity pig = new EntityPig(world), ghast = new EntityGhast(world);
        pig.setPosition(eye.xCoord + dx / n * 9, mc.thePlayer.posY, eye.zCoord + dz / n * 9);
        ghast.setPosition(eye.xCoord + dx / n * 9, mc.thePlayer.posY, eye.zCoord + dz / n * 9);
        check("a pig behind a pillar is hidden, a ghast is not", (Boolean) occluded.invoke(null, world, eye, pig) && !(Boolean) occluded.invoke(null, world, eye, ghast));
        check("what shows a name is never hidden", (Boolean) named.invoke(null, stand) && !(Boolean) named.invoke(null, pig));
    }
}
