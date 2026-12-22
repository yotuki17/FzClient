package dev.fzkc.fzhud.util;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Dev check (-Dfzclient.uitest=decor): a lobby building decorated with 1500 armor stands (heads, blocks, held items,
 * floating texts), one kind after the other: average frame time, allocations and where the client thread was.
 * -Dfzclient.decorvar=off turns every FzClient module off. Client-side entities only, no network, nothing saved.
 */
public final class DecorTest {
    private DecorTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final int N = 1500, SETTLE = 30, MEASURE = 50;
    /** -Dfzclient.decorlook=1: only a few, close and by day, to look at (all kinds of items, texts and heads). */
    private static final boolean LOOK = System.getProperty("fzclient.decorlook") != null;
    private static final String[] KINDS = LOOK ? new String[]{"look", "looktext", "lookglint"} : new String[]{"empty", "head", "block", "hand", "text"};
    private static final List<EntityArmorStand> stands = new ArrayList<EntityArmorStand>();
    private static int nextId = -500000, frames;
    private static long from, allocAt;
    private static volatile boolean measuring;
    private static final Map<String, int[]> hits = new HashMap<String, int[]>();
    private static int samples;

    public static void frame(TickEvent.RenderTickEvent e) {
        if (e.phase == TickEvent.Phase.END && measuring) frames++;
    }

    private static long alloc() {
        return ((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean())
                .getThreadAllocatedBytes(Thread.currentThread().getId());
    }

    public static void tick(Minecraft mc, int w) {
        int t = w - 60;
        if (t < 0) return;
        if (t == 0) {
            mc.gameSettings.limitFramerate = 260;
            mc.gameSettings.enableVsync = false;
            mc.gameSettings.hideGUI = true;
            if ("off".equals(System.getProperty("fzclient.decorvar")))
                for (dev.fzkc.fzhud.config.Module m : dev.fzkc.fzhud.Modules.FEATURES) m.enabled = false;
            sampler(Thread.currentThread());
        }
        if (mc.currentScreen != null) mc.displayGuiScreen(null);
        mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = 0F;
        mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = 0F;
        if (LOOK) { mc.theWorld.setWorldTime(6000); mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = -20F; }
        int step = t / (SETTLE + MEASURE), r = t % (SETTLE + MEASURE), k = step;
        boolean sync = false;
        if (r < SETTLE) mc.renderGlobal.setDisplayListEntitiesDirty();   // new entities in chunks that were empty
        if (k >= KINDS.length) {
            if (r == 0) { LOG.info("decor done"); mc.shutdown(); }
            return;
        }
        if (r == 0) {
            if (!sync) spawn(mc, KINDS[k]);
        }
        if (r == SETTLE) {
            synchronized (hits) { hits.clear(); samples = 0; }
            frames = 0;
            allocAt = alloc();
            from = System.nanoTime();
            measuring = true;
        }
        if (r == SETTLE + MEASURE - 1) {
            measuring = false;
            double ms = (System.nanoTime() - from) / 1e6;
            LOG.info(String.format(Locale.ROOT, "decor %s %s: %.2f ms/frame (%.0f fps) alloc %.0f KB/frame | %s", KINDS[k], sync ? "SYNC" : "norm", ms / Math.max(1, frames),
                    frames * 1000.0 / ms, (alloc() - allocAt) / 1024.0 / Math.max(1, frames), mc.renderGlobal.getDebugInfoEntities()));
            top(KINDS[k] + (sync ? " SYNC" : " norm"));
            net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, "decor_" + KINDS[k] + (sync ? "_sync" : "") + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        }
    }

    private static void spawn(Minecraft mc, String kind) {
        for (EntityArmorStand s : stands) mc.theWorld.removeEntityFromWorld(s.getEntityId());
        stands.clear();
        if ("empty".equals(kind)) return;
        if (LOOK) { look(mc, kind); return; }
        ItemStack[] blocks = {new ItemStack(Blocks.wool, 1, 14), new ItemStack(Blocks.gold_block), new ItemStack(Blocks.glowstone),
                new ItemStack(Blocks.log), new ItemStack(Blocks.quartz_block), new ItemStack(Blocks.oak_stairs)};
        ItemStack[] hand = {new ItemStack(Items.diamond_sword), new ItemStack(Blocks.red_flower), new ItemStack(Items.blaze_rod), new ItemStack(Blocks.planks)};
        for (int i = 0; i < N; i++) {
            int col = i % 30, row = (i / 30) % 10, depth = i / 300;
            EntityArmorStand s = new EntityArmorStand(mc.theWorld);
            double z = mc.thePlayer.posZ + 14 + depth * 4;
            s.setPosition(mc.thePlayer.posX + (col - 14.5) * 0.9, mc.thePlayer.posY + row * 1.0, z);
            s.prevPosX = s.lastTickPosX = s.posX;
            s.prevPosY = s.lastTickPosY = s.posY;
            s.prevPosZ = s.lastTickPosZ = s.posZ;
            NBTTagCompound tag = new NBTTagCompound();
            s.writeEntityToNBT(tag);
            tag.setBoolean("NoGravity", true);
            tag.setBoolean("Invisible", true);
            tag.setBoolean("Small", !"text".equals(kind));
            tag.setBoolean("ShowArms", true);
            s.readEntityFromNBT(tag);
            s.setInvisible(true);
            s.renderDistanceWeight = 16;   // all of them are drawn, like the building in the real lobby
            if ("head".equals(kind)) s.setCurrentItemOrArmor(4, head(i % 60));
            else if ("block".equals(kind)) s.setCurrentItemOrArmor(4, blocks[i % blocks.length].copy());
            else if ("hand".equals(kind)) s.setCurrentItemOrArmor(0, hand[i % hand.length].copy());
            else {
                s.setCustomNameTag("\u00a7a\u00a7lCLICK \u00a7e" + i);
                s.setAlwaysRenderNameTag(true);
            }
            mc.theWorld.addEntityToWorld(nextId--, s);
            stands.add(s);
        }
    }

    private static void look(Minecraft mc, String kind) {
        ItemStack dyed = new ItemStack(Items.leather_chestplate), sword = new ItemStack(Items.diamond_sword), bow = new ItemStack(Items.bow);
        Items.leather_chestplate.setColor(dyed, 0x3366CC);
        sword.addEnchantment(net.minecraft.enchantment.Enchantment.sharpness, 5);
        bow.addEnchantment(net.minecraft.enchantment.Enchantment.power, 5);
        ItemStack[] items = {new ItemStack(Items.diamond_sword), new ItemStack(Blocks.red_flower), new ItemStack(Items.blaze_rod), new ItemStack(Blocks.planks),
                dyed, new ItemStack(Items.potionitem, 1, 8197), new ItemStack(Items.spawn_egg, 1, 50), new ItemStack(Blocks.grass), new ItemStack(Blocks.stained_glass, 1, 3),
                new ItemStack(Blocks.gold_block), new ItemStack(Blocks.oak_stairs), new ItemStack(Items.compass), new ItemStack(Items.golden_apple), new ItemStack(Blocks.leaves), head(1)};
        String[] texts = {"\u00a7a\u00a7lCLICK \u00a7ehere", "\u00a7bBed Wars \u00a77[Lv12]", "\u00a7c\u00a7nunder\u00a7r line", "\u00a7d\u00a7mthrough\u00a7r", "\u00a76\u65e5\u672c\u8a9e \u00a7aabc", "\u00a7oslanted \u00a7fplain", "\u2605 \u272f \u2764 100%", "\u00a78dark \u00a7x\u00a7", "   ", "Fz"};
        for (int i = 0; i < 40; i++) {
            EntityArmorStand s = new EntityArmorStand(mc.theWorld);
            s.setPosition(mc.thePlayer.posX + (i % 8 - 3.5) * 1.1, mc.thePlayer.posY + 1.5 + i / 8, mc.thePlayer.posZ + 6);
            s.prevPosX = s.lastTickPosX = s.posX;
            s.prevPosY = s.lastTickPosY = s.posY;
            s.prevPosZ = s.lastTickPosZ = s.posZ;
            NBTTagCompound tag = new NBTTagCompound();
            s.writeEntityToNBT(tag);
            tag.setBoolean("NoGravity", true);
            tag.setBoolean("Invisible", true);
            tag.setBoolean("ShowArms", true);
            s.readEntityFromNBT(tag);
            s.setInvisible(true);
            s.renderDistanceWeight = 16;
            s.rotationYaw = s.prevRotationYaw = s.renderYawOffset = s.prevRenderYawOffset = s.rotationYawHead = s.prevRotationYawHead = 180;
            if ("look".equals(kind)) s.setCurrentItemOrArmor(i % 2 == 0 ? 0 : 4, items[i % items.length].copy());
            else if ("lookglint".equals(kind)) s.setCurrentItemOrArmor(0, (i % 3 == 0 ? sword : i % 3 == 1 ? bow : items[0]).copy());
            else { s.setCustomNameTag(texts[i % texts.length]); s.setAlwaysRenderNameTag(true); }
            mc.theWorld.addEntityToWorld(nextId--, s);
            stands.add(s);
        }
    }

    /** A custom head the way a server sends it (SkullOwner with a textures property; no skin inside, so no download). */
    private static ItemStack head(int n) {
        GameProfile p = new GameProfile(UUID.nameUUIDFromBytes(("decor" + n).getBytes(StandardCharsets.UTF_8)), "decor" + n);
        p.getProperties().put("textures", new Property("textures", Base64.getEncoder().encodeToString("{\"timestamp\":0,\"textures\":{}}".getBytes(StandardCharsets.UTF_8))));
        ItemStack s = new ItemStack(Items.skull, 1, 3);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("SkullOwner", NBTUtil.writeGameProfile(new NBTTagCompound(), p));
        s.setTagCompound(tag);
        return s;
    }

    private static void sampler(final Thread main) {
        Thread t = new Thread("FzClient-DecorSampler") {
            @Override
            public void run() {
                try {
                    while (true) {
                        Thread.sleep(4);
                        if (!measuring) continue;
                        StackTraceElement[] st = main.getStackTrace();
                        Set<String> seen = new HashSet<String>();
                        synchronized (hits) {
                            samples++;
                            for (int i = 0; i < st.length; i++) {
                                String c = st[i].getClassName();
                                String n = c.substring(c.lastIndexOf('.') + 1) + "." + st[i].getMethodName();
                                if (i == 0) inc("self " + n);
                                if (seen.add(n)) inc("incl " + n);
                            }
                        }
                    }
                } catch (InterruptedException ignored) {
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    private static void inc(String k) {
        int[] v = hits.get(k);
        if (v == null) hits.put(k, v = new int[1]);
        v[0]++;
    }

    private static void top(String kind) {
        synchronized (hits) {
            for (String type : new String[]{"self ", "incl "}) {
                List<Map.Entry<String, int[]>> l = new ArrayList<Map.Entry<String, int[]>>();
                for (Map.Entry<String, int[]> e : hits.entrySet()) if (e.getKey().startsWith(type)) l.add(e);
                Collections.sort(l, new Comparator<Map.Entry<String, int[]>>() {
                    @Override
                    public int compare(Map.Entry<String, int[]> a, Map.Entry<String, int[]> b) { return b.getValue()[0] - a.getValue()[0]; }
                });
                StringBuilder sb = new StringBuilder("decor ").append(kind).append(' ').append(type);
                for (int i = 0; i < Math.min("self ".equals(type) ? 14 : 45, l.size()); i++)
                    sb.append(" | ").append(l.get(i).getValue()[0] * 100 / Math.max(1, samples)).append("% ").append(l.get(i).getKey().substring(5));
                LOG.info(sb.toString());
            }
        }
    }
}
