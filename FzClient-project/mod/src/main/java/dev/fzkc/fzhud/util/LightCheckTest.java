package dev.fzkc.fzhud.util;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Dev check (-Dfzclient.uitest=lightcheck): the faster light checks (LightCheck) must leave exactly the light the game's
 * own code leaves (every block, and every "this block changed" in the same order), in worlds full of mistakes.
 */
public final class LightCheckTest {
    private LightCheckTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    /** Chunks around the player that are copied and put back, and the inner ones the checks run on (light spreads 17 blocks further). */
    private static final int R = 4, INNER = 2;
    private static int fails, at;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("lightcheck " + (ok ? "PASS " : "FAIL ") + what);
    }

    /** One chunk's blocks and light. */
    private static final class Copy {
        final char[][] data = new char[16][];
        final byte[][] block = new byte[16][], sky = new byte[16][];
        int[] heights, rain;
        boolean[] gaps;
        boolean gap;
        int queued, heightMin;
    }

    /** Order-sensitive fingerprint of every notifyLightSet. */
    private static final class Ear implements IWorldAccess {
        long hash = 7;
        int n;
        @Override public void notifyLightSet(BlockPos p) { hash = hash * 1000003L + p.toLong(); n++; }
        @Override public void markBlockForUpdate(BlockPos p) { }
        @Override public void markBlockRangeForRenderUpdate(int a, int b, int c, int d, int e, int f) { }
        @Override public void playSound(String s, double x, double y, double z, float v, float p) { }
        @Override public void playSoundToNearExcept(EntityPlayer e, String s, double x, double y, double z, float v, float p) { }
        @Override public void spawnParticle(int i, boolean b, double x, double y, double z, double a, double c, double d, int... p) { }
        @Override public void onEntityAdded(Entity e) { }
        @Override public void onEntityRemoved(Entity e) { }
        @Override public void playRecord(String s, BlockPos p) { }
        @Override public void broadcastSound(int i, BlockPos p, int d) { }
        @Override public void playAuxSFX(EntityPlayer pl, int i, BlockPos p, int d) { }
        @Override public void sendBlockBreakProgress(int b, BlockPos p, int g) { }
    }

    private static Field queued, heightMin, rain, gaps, gap, dark;

    private static Field field(Class<?> c, String... names) throws Exception {
        for (String n : names) {
            try {
                Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(names[0]);
    }

    private static Copy copy(Chunk c) throws Exception {
        Copy k = new Copy();
        ExtendedBlockStorage[] s = c.getBlockStorageArray();
        for (int i = 0; i < 16; i++) {
            if (s[i] == null) continue;
            k.data[i] = s[i].getData().clone();
            k.block[i] = s[i].getBlocklightArray().getData().clone();
            if (s[i].getSkylightArray() != null) k.sky[i] = s[i].getSkylightArray().getData().clone();
        }
        k.heights = c.getHeightMap().clone();
        k.rain = ((int[]) rain.get(c)).clone();
        k.gaps = ((boolean[]) gaps.get(c)).clone();
        k.gap = gap.getBoolean(c);
        k.queued = queued.getInt(c);
        k.heightMin = heightMin.getInt(c);
        return k;
    }

    private static void put(Chunk c, Copy k) throws Exception {
        ExtendedBlockStorage[] s = c.getBlockStorageArray();
        for (int i = 0; i < 16; i++) {
            if (k.data[i] == null) { s[i] = null; continue; }
            ExtendedBlockStorage n = new ExtendedBlockStorage(i << 4, k.sky[i] != null);
            n.setData(k.data[i].clone());
            n.setBlocklightArray(new NibbleArray(k.block[i].clone()));
            if (k.sky[i] != null) n.setSkylightArray(new NibbleArray(k.sky[i].clone()));
            n.removeInvalidBlocks();
            s[i] = n;
        }
        System.arraycopy(k.heights, 0, c.getHeightMap(), 0, 256);
        System.arraycopy(k.rain, 0, (int[]) rain.get(c), 0, 256);
        System.arraycopy(k.gaps, 0, (boolean[]) gaps.get(c), 0, 256);
        gap.setBoolean(c, k.gap);
        queued.setInt(c, k.queued);
        heightMin.setInt(c, k.heightMin);
    }

    private static String diff(Copy a, Copy b) {
        for (int i = 0; i < 16; i++) {
            if ((a.data[i] == null) != (b.data[i] == null)) return "section " + i + " made only once";
            if (a.data[i] == null) continue;
            if (!Arrays.equals(a.data[i], b.data[i])) return "blocks of section " + i;
            if (!Arrays.equals(a.block[i], b.block[i])) return "block light of section " + i;
            if (!Arrays.equals(a.sky[i], b.sky[i])) return "sky light of section " + i;
        }
        return !Arrays.equals(a.heights, b.heights) ? "height map" : !Arrays.equals(a.rain, b.rain) ? "rain map"
                : !Arrays.equals(a.gaps, b.gaps) || a.gap != b.gap ? "gaps" : a.queued != b.queued ? "progress" : a.heightMin != b.heightMin ? "lowest height" : null;
    }

    private static List<Chunk> chunks(WorldClient w, int cx, int cz, int r) {
        List<Chunk> l = new ArrayList<Chunk>();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            Chunk c = w.getChunkFromChunkCoords(cx + x, cz + z);
            if (!c.isEmpty()) l.add(c);
        }
        return l;
    }

    private static final IBlockState[] FILL = {Blocks.stone.getDefaultState(), Blocks.glowstone.getDefaultState(), Blocks.torch.getDefaultState(),
            Blocks.water.getDefaultState(), Blocks.leaves.getDefaultState(), Blocks.glass.getDefaultState(), Blocks.air.getDefaultState(),
            Blocks.lava.getDefaultState(), Blocks.ice.getDefaultState(), Blocks.stone_slab.getDefaultState(), Blocks.redstone_torch.getDefaultState()};

    /** Islands, caves, lamps, water, leaves, holes in the light: everything the light code has a rule for. */
    private static void spoil(WorldClient w, List<Chunk> cs, Random r, int kind) {
        boolean noSky = w.provider.getHasNoSky();
        for (Chunk c : cs) {
            ExtendedBlockStorage[] s = c.getBlockStorageArray();
            if (noSky) for (int i = 0; i < 16; i++) if (s[i] != null) {
                ExtendedBlockStorage n = new ExtendedBlockStorage(i << 4, false);
                n.setData(s[i].getData());
                n.setBlocklightArray(s[i].getBlocklightArray());
                n.removeInvalidBlocks();
                s[i] = n;
            }
            if (kind == 1) for (int i = 0; i < 16; i++) if (r.nextInt(3) == 0) s[i] = null;   // like islands in the void
            for (int n = 0; n < (kind == 0 ? 60 : 900); n++) {
                int x = r.nextInt(16), y = r.nextInt(256), z = r.nextInt(16);
                ExtendedBlockStorage e = s[y >> 4];
                if (e == null) {
                    if (r.nextInt(6) != 0) continue;
                    s[y >> 4] = e = new ExtendedBlockStorage(y >> 4 << 4, !noSky);
                }
                int what = r.nextInt(3);
                if (what == 0) e.set(x, y & 15, z, FILL[r.nextInt(FILL.length)]);
                else if (what == 1) e.setExtBlocklightValue(x, y & 15, z, r.nextInt(16));
                else if (!noSky) e.setExtSkylightValue(x, y & 15, z, r.nextInt(16));
            }
            if (kind != 0) for (int n = 0; n < 40; n++) c.getHeightMap()[r.nextInt(256)] = r.nextInt(200);
        }
    }

    /** What the game does with light, the same for every way: ns of the chunk checks, single checks, blocks changed, height maps. */
    private static long[] work(WorldClient w, List<Chunk> cs, int cx, int cz, long seed, boolean blocks) throws Exception {
        Random r = new Random(seed);
        long t0 = System.nanoTime();
        for (int pass = 0; pass < 512; pass += 16) {
            for (Chunk c : cs) for (int i = 0; i < 16; i++) c.enqueueRelightChecks();
        }
        long t1 = System.nanoTime();
        for (int n = 0; n < 2000; n++) {
            w.checkLight(new BlockPos((cx << 4) + r.nextInt(96) - 40, r.nextInt(262) - 3, (cz << 4) + r.nextInt(96) - 40));
        }
        long t2 = System.nanoTime();
        if (blocks) {
            // bridges, towers and holes: 40 of them, 25 blocks each; the chunks' own tick after every block
            for (int b = 0; b < 40; b++) {
                int x = (cx << 4) + r.nextInt(64) - 24, y = r.nextInt(250), z = (cz << 4) + r.nextInt(64) - 24, dir = r.nextInt(6);
                IBlockState s = FILL[r.nextInt(FILL.length)];
                for (int n = 0; n < 25; n++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (y >= 0 && y < 256 && !w.getBlockState(p).getBlock().hasTileEntity(w.getBlockState(p))) w.setBlockState(p, s, 3);
                    w.getChunkFromBlockCoords(p).func_150804_b(false);
                    x += LIGHT_DX[dir];
                    y += LIGHT_DY[dir];
                    z += LIGHT_DZ[dir];
                }
            }
        }
        long t3 = System.nanoTime();
        if (blocks) {
            for (Chunk c : cs) {
                c.generateSkylightMap();
                c.getBlockStorageArray()[r.nextInt(16)] = null;
                c.getHeightMap()[r.nextInt(256)] = r.nextInt(256);
                heightMap.invoke(c);
                c.generateSkylightMap();
            }
        }
        return new long[]{t1 - t0, t2 - t1, t3 - t2, System.nanoTime() - t3};
    }

    private static final int[] LIGHT_DX = {0, 0, 1, -1, 0, 0}, LIGHT_DY = {1, -1, 0, 0, 0, 0}, LIGHT_DZ = {0, 0, 0, 0, 1, -1};
    private static java.lang.reflect.Method heightMap;

    public static void frame(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.phase != TickEvent.Phase.START || mc.theWorld == null || mc.thePlayer == null) return;
        if (++at != 400) return;
        try {
            run(mc);
        } catch (Throwable e) {
            LOG.error("lightcheck", e);
            fails++;
        }
        LightCheck.testOff = false;
        LOG.info("lightcheck done fails=" + fails);
        mc.shutdown();
    }

    private static void run(Minecraft mc) throws Exception {
        WorldClient w = mc.theWorld;
        queued = field(Chunk.class, "queuedLightChecks", "field_76649_t");
        heightMin = field(Chunk.class, "heightMapMinimum", "field_82912_p");
        rain = field(Chunk.class, "precipitationHeightMap", "field_76638_b");
        gaps = field(Chunk.class, "updateSkylightColumns", "field_76639_c");
        gap = field(Chunk.class, "isGapLightingUpdated", "field_76650_s");
        dark = field(net.minecraft.world.WorldProvider.class, "hasNoSky", "field_76576_e");
        for (java.lang.reflect.Method m : Chunk.class.getDeclaredMethods()) if (m.getName().equals("generateHeightMap") || m.getName().equals("func_76590_a")) heightMap = m;
        heightMap.setAccessible(true);
        int cx = MathHelper.floor_double(mc.thePlayer.posX) >> 4, cz = MathHelper.floor_double(mc.thePlayer.posZ) >> 4;
        List<Chunk> cs = chunks(w, cx, cz, R), in = chunks(w, cx, cz, INNER);
        check("chunks around: " + cs.size(), cs.size() == (2 * R + 1) * (2 * R + 1));
        check("switched on", LightCheck.on(w));
        List<Chunk> loaded = new ArrayList<Chunk>(cs);
        Chunk blank = w.getChunkProvider().provideChunk(1000000, 1000000);
        check("the chunk for places without one", blank.isEmpty());
        cs.add(blank);
        List<Copy> real = new ArrayList<Copy>();
        for (Chunk c : cs) real.add(copy(c));
        for (int round = 0; round < 6; round++) {
            // 0: the world as it is, 1 + 3: a few mistakes, 2 + 4: islands in the void, 4: a chunk is missing, 5: like the nether
            for (int i = 0; i < cs.size(); i++) put(cs.get(i), real.get(i));
            dark.setBoolean(w.provider, round == 5);
            Random r = new Random(100 + round);
            if (round > 0) spoil(w, loaded, r, round == 1 || round == 3 ? 0 : 1);
            if (round == 4) {
                Chunk gone = in.get(in.size() / 2 + 1 + 5);
                w.doPreChunk(gone.xPosition, gone.zPosition, false);
                check("the hole is really there", w.getChunkProvider().provideChunk(gone.xPosition, gone.zPosition).isEmpty());
            }
            for (Chunk c : cs) queued.setInt(c, 0);
            List<Copy> from = new ArrayList<Copy>();
            for (Chunk c : cs) from.add(copy(c));
            long[][] ns = new long[3][];
            List<Copy> want = null;
            java.util.BitSet marks = null;
            Ear ear = null;
            // the game's own way, ours with somebody else listening, ours alone (as in the real game)
            for (int way = 0; way < 3; way++) {
                for (int i = 0; i < cs.size(); i++) put(cs.get(i), from.get(i));
                LightCheck.testOff = way == 0;
                Ear e = new Ear();
                if (way < 2) w.addWorldAccess(e);
                marks(mc, false);
                ns[way] = work(w, in, cx, cz, round, true);
                w.removeWorldAccess(e);
                java.util.BitSet m = marks(mc, false);
                List<Copy> got = new ArrayList<Copy>();
                for (Chunk c : cs) got.add(copy(c));
                if (way == 0) {
                    want = got;
                    marks = m;
                    ear = e;
                    int changed = 0;
                    for (int i = 0; i < cs.size(); i++) if (diff(got.get(i), from.get(i)) != null) changed++;
                    LOG.info("lightcheck round " + round + ": " + changed + " chunks changed, " + e.n + " blocks told, " + m.cardinality() + " pieces to redraw");
                    continue;
                }
                String d = null;
                for (int i = 0; i < cs.size() && d == null; i++) {
                    String x = diff(want.get(i), got.get(i));
                    if (x != null) d = "chunk " + i + ": " + x;
                }
                String who = "round " + round + (way == 1 ? " (with a listener)" : " (alone)");
                check(who + ": same light and heights" + (d != null ? " - " + d : ""), d == null);
                check(who + ": same pieces of the world to redraw (" + m.cardinality() + ")", marks.equals(m));
                if (way == 1) check(who + ": told in the same order (" + e.n + ")", e.n == ear.n && e.hash == ear.hash);
            }
            LOG.info(String.format(Locale.ROOT, "lightcheck round %d ms: chunk checks %.0f -> %.0f, single checks %.1f -> %.1f, 1000 blocks %.0f -> %.0f, height maps %.1f -> %.1f", round,
                    ns[0][0] / 1e6, ns[2][0] / 1e6, ns[0][1] / 1e6, ns[2][1] / 1e6, ns[0][2] / 1e6, ns[2][2] / 1e6, ns[0][3] / 1e6, ns[2][3] / 1e6));
            // once more with nothing left to do
            long[][] calm = new long[2][];
            for (int way = 0; way < 2; way++) {
                LightCheck.testOff = way == 0;
                for (Chunk c : cs) queued.setInt(c, 0);
                calm[way] = work(w, in, cx, cz, 50, false);
            }
            LOG.info(String.format(Locale.ROOT, "lightcheck round %d settled: one tick's 10 chunk checks %.3f -> %.3f ms", round,
                    calm[0][0] / 1e6 / (512.0 * in.size()) * 10, calm[1][0] / 1e6 / (512.0 * in.size()) * 10));
        }
        dark.setBoolean(w.provider, false);
        active(mc, w);
    }

    /** Which render chunks want to be rebuilt now; then none of them does. */
    private static java.util.BitSet marks(Minecraft mc, boolean value) throws Exception {
        net.minecraft.client.renderer.ViewFrustum v = (net.minecraft.client.renderer.ViewFrustum) field(net.minecraft.client.renderer.RenderGlobal.class, "viewFrustum", "field_175008_n").get(mc.renderGlobal);
        java.util.BitSet s = new java.util.BitSet();
        for (int i = 0; i < v.renderChunks.length; i++) {
            if (v.renderChunks[i].isNeedsUpdate()) s.set(i);
            v.renderChunks[i].setNeedsUpdate(value);
        }
        return s;
    }

    /** The list of chunks near players: the same set as the game's loop. */
    private static void active(Minecraft mc, WorldClient w) {
        Random r = new Random(5);
        boolean same = true;
        long game = 0, ours = 0;
        for (int n = 0; n < 40; n++) {
            List<EntityPlayer> ps = new ArrayList<EntityPlayer>();
            int count = n == 0 ? 1 : n < 20 ? 100 : 1 + r.nextInt(30), spread = n % 3 == 0 ? 40 : n % 3 == 1 ? 200 : 3000;
            for (int i = 0; i < count; i++) {
                EntityOtherPlayerMP p = new EntityOtherPlayerMP(w, new com.mojang.authlib.GameProfile(new java.util.UUID(n, i), "p" + i));
                p.posX = (r.nextDouble() - 0.5) * spread;
                p.posZ = (r.nextDouble() - 0.5) * spread;
                ps.add(p);
            }
            int l = 2 + r.nextInt(14);
            Set<ChunkCoordIntPair> want = new HashSet<ChunkCoordIntPair>(), got = new HashSet<ChunkCoordIntPair>();
            long t0 = System.nanoTime();
            for (EntityPlayer p : ps) {
                int j = MathHelper.floor_double(p.posX / 16.0D), k = MathHelper.floor_double(p.posZ / 16.0D);
                for (int x = -l; x <= l; x++) for (int z = -l; z <= l; z++) want.add(new ChunkCoordIntPair(x + j, z + k));
            }
            long t1 = System.nanoTime();
            boolean done = LightCheck.activeChunks(w, ps, l, got);
            long t2 = System.nanoTime();
            if (n >= 10 && n < 20) {
                game += t1 - t0;
                ours += t2 - t1;
            }
            if (!done || !want.equals(got)) {
                same = false;
                LOG.info("lightcheck active: players=" + count + " r=" + l + " spread=" + spread + " done=" + done + " " + want.size() + "/" + got.size());
            }
        }
        check("chunks near players: the same set", same);
        LOG.info(String.format(Locale.ROOT, "lightcheck chunks near 100 players: %.2f -> %.2f ms a tick", game / 1e7, ours / 1e7));
        EntityOtherPlayerMP far = new EntityOtherPlayerMP(w, new com.mojang.authlib.GameProfile(new java.util.UUID(1, 1), "far"));
        far.posX = 2e7;
        check("players very far apart: left to the game", !LightCheck.activeChunks(w, Arrays.<EntityPlayer>asList(mc.thePlayer, far), 8, new HashSet<ChunkCoordIntPair>()));
    }
}
