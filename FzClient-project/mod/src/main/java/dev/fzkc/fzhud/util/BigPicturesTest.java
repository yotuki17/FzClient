package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.cosmetic.Cosmetics;
import dev.fzkc.fzhud.cosmetic.Equip;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.integration.FzUsers;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=bigpictures, with a resource pack that has big pictures): what BigPictures brought in
 * must be what the game loads itself (every pixel, the filters, the sides with a shader pack), before and after a
 * resource reload. Then the moving capes (read in the background) and the CPU numbers (asked in the background).
 */
public final class BigPicturesTest {
    private BigPicturesTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails, step, since, big;
    private static Set<String> all;
    private static long capeNs, cpuNs;
    private static int capeTicks = -1;
    private static long reloadNs;
    /** Another player who wears a moving cape here and has a cape of the game's own. */
    private static AbstractClientPlayer wearer;
    private static final ResourceLocation OWN = new ResourceLocation("textures/entity/steve.png");
    private static boolean wrongCape;
    private static ResourceLocation seenCape;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("bigpictures " + (ok ? "PASS " : "FAIL ") + what);
    }

    private static int[] pixels(int id, int[] look) {
        GlStateManager.bindTexture(id);
        look[0] = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        look[1] = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        look[2] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        look[3] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
        look[4] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
        look[5] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T);
        look[6] = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL);
        int n = look[0] * look[1];
        IntBuffer b = BufferUtils.createIntBuffer(Math.max(1, n));
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, b);
        int[] px = new int[n];
        b.get(px);
        return px;
    }

    private static int side(AbstractTexture t, String field) throws Exception {
        Object m = AbstractTexture.class.getMethod("getMultiTexID").invoke(t);
        return m.getClass().getField(field).getInt(m);
    }

    private static void compare(Minecraft mc, String when) throws Exception {
        boolean shaders = FontCache.shaderPackOn();
        double sum = 0;
        int ours = 0;
        for (String name : BigPictures.LIST) {
            ResourceLocation at = new ResourceLocation("textures/" + name + ".png");
            ITextureObject t = mc.getTextureManager().getTexture(at);
            if (!(t instanceof BigPictures.Big)) continue;
            ours++;
            SimpleTexture g = new SimpleTexture(at);
            GL11.glFinish();
            long t0 = System.nanoTime();
            g.loadTexture(mc.getResourceManager());
            GL11.glFinish();
            double ms = (System.nanoTime() - t0) / 1e6;
            sum += ms;
            int[] a = new int[7], b = new int[7];
            StringBuilder odd = new StringBuilder();
            if (!Arrays.equals(pixels(g.getGlTextureId(), a), pixels(t.getGlTextureId(), b))) odd.append(" pixels");
            // (OptiFine leaves "highest level" at 1000 with a shader pack; there is only the one level, so it means nothing)
            if (shaders && a[6] == 1000 && b[6] == 0) a[6] = 0;
            if (!Arrays.equals(a, b)) odd.append(" settings ").append(Arrays.toString(a)).append(Arrays.toString(b));
            if (shaders) for (String f : new String[]{"norm", "spec"}) {
                int[] x = new int[7], y = new int[7];
                int[] na = pixels(side(g, f), x), nb = pixels(side((AbstractTexture) t, f), y);
                for (int v : na) if (v != nb[0]) { odd.append(' ').append(f).append(String.format(" %08x %08x", v, nb[0])); break; }
            }
            check(String.format("%s: %s %dx%d the same (the game takes %.0f ms for it)%s", when, name, a[0], a[1], ms, odd), odd.length() == 0);
            g.deleteGlTexture();
        }
        LOG.info(String.format("bigpictures %s shaders=%s: %d pictures, %.0f ms of waiting saved, longest piece %.2f ms", when, shaders, ours, sum, BigPictures.longestNs / 1e6));
        check(when + ": " + ours + " big pictures are there", ours > 0 && ours == big);
    }

    /** Which pictures read ahead are in the texture manager. */
    private static Set<String> there(Minecraft mc) {
        Set<String> n = new TreeSet<String>();
        for (String name : BigPictures.LIST) if (mc.getTextureManager().getTexture(new ResourceLocation("textures/" + name + ".png")) instanceof BigPictures.Big) n.add(name);
        return n;
    }

    /** Those of the first time that are missing now, but not because the game itself drew them first. */
    private static Set<String> missing(Minecraft mc) {
        Set<String> n = new TreeSet<String>(all);
        n.removeAll(there(mc));
        for (Iterator<String> i = n.iterator(); i.hasNext(); ) if (mc.getTextureManager().getTexture(new ResourceLocation("textures/" + i.next() + ".png")) != null) i.remove();
        return n;
    }

    private static long reload(Minecraft mc) {
        long t = System.nanoTime();
        mc.refreshResources();
        GL11.glFinish();
        return System.nanoTime() - t;
    }

    private static AbstractClientPlayer wearer(Minecraft mc, String cape) {
        Modules.cosmetics.enabled = true;
        Modules.cosOthers.value = true;
        GameProfile g = new GameProfile(UUID.fromString("00000000-0000-4000-8000-0000000000f2"), "Fz_Cape");
        final NetworkPlayerInfo info = new NetworkPlayerInfo(g);
        ReflectionHelper.setPrivateValue(NetworkPlayerInfo.class, info, OWN, "locationCape", "field_178862_f");
        ReflectionHelper.<Set<UUID>, FzUsers>getPrivateValue(FzUsers.class, null, "users").add(g.getId());
        Equip e = new Equip();
        e.cape = cape;
        ReflectionHelper.<Map<UUID, Equip>, Cosmetics>getPrivateValue(Cosmetics.class, null, "others").put(g.getId(), e);
        return new EntityOtherPlayerMP(mc.theWorld, g) {
            @Override protected NetworkPlayerInfo getPlayerInfo() { return info; }
        };
    }

    public static void tick(Minecraft mc, int w) {
        try {
            since++;
            if (step == 0 && (BigPictures.finished || since > 1200)) {
                step = 1;
                since = 0;
                all = there(mc);
                check("read ahead: " + BigPictures.brought + " pictures", BigPictures.brought > 0);
                reloadNs = reload(mc);
                int left = there(mc).size();
                check("a resource reload does not load what nobody has drawn (" + left + " of " + all.size() + " loaded)", left < all.size() / 4);
                check("resource reload starts over", !BigPictures.finished);
            } else if (step == 1 && (BigPictures.finished || since > 1200)) {
                step = 2;
                since = 0;
                big = there(mc).size();
                check("read ahead again: " + big + " of " + all.size() + ", missing " + missing(mc), big > all.size() / 2 && missing(mc).isEmpty());
                compare(mc, "first");
                long drawn = reload(mc);
                LOG.info(String.format("bigpictures a reload takes %.0f ms when nobody has drawn them, %.0f ms when all were drawn", reloadNs / 1e6, drawn / 1e6));
                compare(mc, "after a reload");
            } else if (step == 2 && (BigPictures.finished || since > 1200)) {
                step = 3;
                since = 0;
                check("nothing is brought in twice", BigPictures.finished && BigPictures.brought == 0);
            } else if (step == 3) {
                if (since == 1) {
                    wearer = wearer(mc, "galaxy");
                    wrongCape = wearer.getLocationCape() == OWN;
                    // the packs are exchanged while the thread is reading the capes
                    for (String id : Equip.CAPES) if (!id.isEmpty()) Cosmetics.capeTexture(id);
                    mc.refreshResources();
                    return;
                }
                ResourceLocation worn = wearer.getLocationCape();
                if (worn == OWN) wrongCape = true;
                if (worn != null) seenCape = worn;
                // the capes: each frame asks for all of them, as the Cosmetics page does
                int there = 0, moving = 0;
                for (String id : Equip.CAPES) {
                    if (id.isEmpty()) continue;
                    long t = System.nanoTime();
                    ResourceLocation r = Cosmetics.capeTexture(id);
                    capeNs = Math.max(capeNs, System.nanoTime() - t);
                    if (r != null) there++;
                    if (r != null && r.getResourcePath().startsWith("dynamic/")) moving++;
                }
                if (there == Equip.CAPES.length - 1 && capeTicks < 0) capeTicks = since;
                long t = System.nanoTime();
                FrameStats.sampleCpu();
                cpuNs = Math.max(cpuNs, System.nanoTime() - t);
                if (since == 100) {
                    check(String.format("all %d capes after %d ticks, longest call %.1f ms", Equip.CAPES.length - 1, capeTicks, capeNs / 1e6), capeTicks > 0);
                    check("17 of them move, also those that were read during a resource reload (" + moving + ")", moving == 17);
                    check("while a cape is read, the player's other cape is not shown; then " + seenCape, !wrongCape && seenCape != null && seenCape.getResourcePath().startsWith("dynamic/"));
                    check(String.format("CPU numbers: %.1f cores, whole PC %.0f %%, longest call %.2f ms", FrameStats.gameCores(), FrameStats.systemLoad() * 100, cpuNs / 1e6),
                            FrameStats.gameCores() > 0 && FrameStats.systemLoad() >= 0 && cpuNs < 5_000_000L);
                    int err = GL11.glGetError();
                    check("no GL error (" + err + ")", err == 0);
                    LOG.info("bigpictures done fails=" + fails);
                    mc.shutdown();
                }
            }
        } catch (Throwable t) {
            LOG.error("bigpictures FAIL", t);
            mc.shutdown();
        }
    }
}
