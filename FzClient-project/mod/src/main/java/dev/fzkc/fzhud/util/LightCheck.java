package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.boot.FzMixinPlugin;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.apache.logging.log4j.LogManager;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * The client's light without the detours (Performance → "明るさの計算を速くする"). The same steps in the same order with the
 * same result, but on the chunks' own arrays: the game looks up world, chunk and section anew for every single number
 * and makes an object for every position. For the client's world on the client's thread only; what is rare (the edge of
 * the world, blocks of mods whose light depends on the place) is still asked from the game's own code.
 * <ul>
 * <li>{@link #check}: World.checkLightFor, which follows a change of light block by block (a block placed or broken, an
 * explosion, a new part of a bridge).</li>
 * <li>{@link #recheck}: Chunk.enqueueRelightChecks, the check every chunk gets in its first minutes, 10 chunks a tick.</li>
 * <li>{@link #heights}: Chunk.generateSkylightMap / generateHeightMap, when a chunk arrives or grows by a section.</li>
 * <li>{@link #activeChunks}: the list of chunks near players, built once per chunk instead of once per player: in a
 * lobby with 100 players that was tens of thousands of objects a tick.</li>
 * </ul>
 */
public final class LightCheck {
    private LightCheck() {}

    /** What the world gives to this class (mixin/MixinWorldLight). */
    public interface Access {
        /** The game's own World.getRawLight. */
        int fzhud$raw(BlockPos pos, EnumSkyBlock type);

        List<IWorldAccess> fzhud$listeners();
    }

    /** Down, up, north, south, west, east: the order of EnumFacing.values(). */
    private static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    /** The world ends at 30 million: near it everything is left to the game. */
    private static final int EDGE = 29_999_000;

    private static Thread client;

    /** Off for the dev test's comparison with the game's own code. */
    static boolean testOff;

    /** 1 = the game's light code is as it should be, 2 = another mod has changed it: its way counts then. */
    private static int code;

    public static boolean on(World w) {
        if (w == null || !w.isRemote || testOff) return false;
        if (code != 1) {
            if (code == 2) return false;
            // (World is loaded, and Chunk since this class is: the plugin has seen both)
            String other = System.getProperty(FzMixinPlugin.OTHER_LIGHT);
            code = other == null ? 1 : 2;
            if (other != null) LogManager.getLogger("FzClient-Light").info("light is worked out the game's way: another mod changes that code ({})", other);
            return on(w);
        }
        Thread t = Thread.currentThread();
        if (t != client) {
            if (client != null || !Minecraft.getMinecraft().isCallingFromMinecraftThread()) return false;
            client = t;
        }
        return Modules.optimize.enabled && Modules.optLight.get() && w.getWorldType() != WorldType.DEBUG_WORLD && w instanceof Access;
    }

    // ---------------------------------------------------------------- the chunks around a block

    /** The chunks within 17 blocks (at most 4 x 4), and their arrays. */
    private static final Chunk[] grid = new Chunk[16];
    private static final ExtendedBlockStorage[][] sections = new ExtendedBlockStorage[16][];
    private static final int[][] heights = new int[16][];
    private static World gridWorld;
    private static int gridX, gridZ, gridX1, gridZ1;
    private static boolean noSky;

    /** World.isAreaLoaded(pos, 17, false), and takes the chunks into the grid. */
    private static boolean area(World w, int x, int y, int z) {
        if (y + 17 < 0 || y - 17 >= 256) return false;
        int x0 = x - 17 >> 4, x1 = x + 17 >> 4, z0 = z - 17 >> 4, z1 = z + 17 >> 4;
        // within one recheck no chunk comes or goes: the last grid is still right
        if (gridWorld == w && x0 == gridX && x1 == gridX1 && z0 == gridZ && z1 == gridZ1) return true;
        clear();
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                Chunk c = w.getChunkProvider().chunkExists(cx, cz) ? w.getChunkFromChunkCoords(cx, cz) : null;
                if (c == null || c.isEmpty()) {
                    clear();
                    return false;
                }
                int i = cx - x0 << 2 | cz - z0;
                grid[i] = c;
                sections[i] = c.getBlockStorageArray();
                heights[i] = c.getHeightMap();
            }
        }
        gridX = x0;
        gridZ = z0;
        gridX1 = x1;
        gridZ1 = z1;
        noSky = w.provider.getHasNoSky();
        gridWorld = w;
        return true;
    }

    /** Nothing of the world is kept. */
    private static void clear() {
        gridWorld = null;
        Arrays.fill(grid, null);
        Arrays.fill(sections, null);
        Arrays.fill(heights, null);
    }

    /** Index in the grid, -1 outside of it (a neighbour can be 18 blocks away). */
    private static int cell(int x, int z) {
        int cx = (x >> 4) - gridX, cz = (z >> 4) - gridZ;
        if (((cx | cz) & ~3) != 0) return -1;
        int i = cx << 2 | cz;
        return grid[i] != null ? i : -1;
    }

    /** World.getLightFor. */
    private static int light(World w, EnumSkyBlock type, boolean sky, int x, int y, int z) {
        if (y < 0) y = 0;
        if (y > 255) return sky ? 15 : 0;
        int i = cell(x, z);
        if (i < 0) return w.getLightFor(type, new BlockPos(x, y, z));
        ExtendedBlockStorage s = sections[i][y >> 4];
        if (s == null) return sky && y >= heights[i][(z & 15) << 4 | x & 15] ? 15 : 0;
        if (sky) return noSky ? 0 : s.getExtSkylightValue(x & 15, y & 15, z & 15);
        return s.getExtBlocklightValue(x & 15, y & 15, z & 15);
    }

    /** World.getRawLight: the light a block should have, from itself and its six neighbours. */
    private static int raw(World w, EnumSkyBlock type, boolean sky, int x, int y, int z) {
        int i = y < 0 || y > 255 ? -1 : cell(x, z);
        if (i < 0) return ((Access) w).fzhud$raw(new BlockPos(x, y, z), type);
        if (sky && y >= heights[i][(z & 15) << 4 | x & 15]) return 15;
        ExtendedBlockStorage s = sections[i][y >> 4];
        int best = 0, loss = 1;
        if (s != null) {
            Block b = s.getBlockByExtId(x & 15, y & 15, z & 15);
            if (b != Blocks.air) {
                if (BY_PLACE.get(b.getClass())) return ((Access) w).fzhud$raw(new BlockPos(x, y, z), type);
                int own = b.getLightValue();
                loss = b.getLightOpacity();
                if (!sky) best = own;
                if (loss >= 15 && own > 0 || loss < 1) loss = 1;
                if (loss >= 15) return 0;
                if (best >= 14) return best;
            }
        }
        for (int d = 0; d < 6; d++) {
            int l = light(w, type, sky, x + DX[d], y + DY[d], z + DZ[d]) - loss;
            if (l > best) best = l;
            if (best >= 14) return best;
        }
        return best;
    }

    /** World.getBlockState(pos).getBlock().getLightOpacity(). */
    private static int opacity(World w, int x, int y, int z) {
        if (y < 0 || y > 255) return 0;
        int i = cell(x, z);
        if (i < 0) return w.getBlockState(new BlockPos(x, y, z)).getBlock().getLightOpacity();
        ExtendedBlockStorage s = sections[i][y >> 4];
        return s == null ? 0 : s.getBlockByExtId(x & 15, y & 15, z & 15).getLightOpacity();
    }

    /** World.setLightFor. */
    private static void set(World w, EnumSkyBlock type, boolean sky, int x, int y, int z, int v) {
        if (y < 0 || y > 255) return;
        int i = cell(x, z);
        if (i < 0) {
            w.setLightFor(type, new BlockPos(x, y, z), v);
            return;
        }
        Chunk c = grid[i];
        ExtendedBlockStorage s = sections[i][y >> 4];
        if (s == null) {
            c.setLightFor(type, new BlockPos(x, y, z), v);   // makes the section
        } else {
            c.setChunkModified();
            if (!sky) s.setExtBlocklightValue(x & 15, y & 15, z & 15, v);
            else if (!noSky) s.setExtSkylightValue(x & 15, y & 15, z & 15, v);
        }
        tell(w, x, y, z);
    }

    /** Blocks of mods whose light value or opacity depends on the place: those are asked by the game's own code. */
    private static final ClassValue<Boolean> BY_PLACE = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                for (Class<?> c = type; c != null && c != Block.class; c = c.getSuperclass()) {
                    for (Method m : c.getDeclaredMethods()) {
                        if (m.getParameterTypes().length == 2 && (m.getName().equals("getLightValue") || m.getName().equals("getLightOpacity"))) return true;
                    }
                }
                return false;
            } catch (Throwable e) {
                return true;   // refers to a class that is not there
            }
        }
    };

    // ---------------------------------------------------------------- World.checkLightFor

    private static final int[] list = new int[32768];
    /** A check is running (its arrays are in use): a check asked for by a listener meanwhile is the game's. */
    private static boolean working;

    public static boolean can(BlockPos p) {
        return !working && p.getX() > -EDGE && p.getX() < EDGE && p.getZ() > -EDGE && p.getZ() < EDGE;
    }

    public static boolean check(World w, EnumSkyBlock type, BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        if (!many) startRound(w);
        working = true;
        try {
            if (!area(w, x, y, z)) return false;
            follow(w, type, type == EnumSkyBlock.SKY, x, y, z);
            return true;
        } finally {
            working = false;
            if (!many) clear();
        }
    }

    private static int away(int x, int y, int z) {
        return Math.abs(x) + Math.abs(y) + Math.abs(z);
    }

    private static void follow(World w, EnumSkyBlock type, boolean sky, int cx, int cy, int cz) {
        int i = 0, j = 0;
        int is = light(w, type, sky, cx, cy, cz), should = raw(w, type, sky, cx, cy, cz);
        if (should == is) return;
        if (should > is) list[j++] = 32 | 32 << 6 | 32 << 12;
        else {
            // darker: first everything that had its light from here goes dark
            list[j++] = 32 | 32 << 6 | 32 << 12 | is << 18;
            while (i < j) {
                int e = list[i++];
                int x = (e & 63) - 32 + cx, y = (e >> 6 & 63) - 32 + cy, z = (e >> 12 & 63) - 32 + cz, l = e >> 18 & 15;
                if (light(w, type, sky, x, y, z) != l) continue;
                set(w, type, sky, x, y, z, 0);
                if (l == 0 || away(x - cx, y - cy, z - cz) >= 17) continue;
                for (int d = 0; d < 6; d++) {
                    int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                    int left = l - Math.max(1, opacity(w, nx, ny, nz));
                    if (light(w, type, sky, nx, ny, nz) == left && j < list.length) {
                        list[j++] = nx - cx + 32 | ny - cy + 32 << 6 | nz - cz + 32 << 12 | left << 18;
                    }
                }
            }
            i = 0;
        }
        // then every block takes the light it should have, and its darker neighbours are looked at
        while (i < j) {
            int e = list[i++];
            int x = (e & 63) - 32 + cx, y = (e >> 6 & 63) - 32 + cy, z = (e >> 12 & 63) - 32 + cz;
            int old = light(w, type, sky, x, y, z), now = raw(w, type, sky, x, y, z);
            if (now == old) continue;
            set(w, type, sky, x, y, z, now);
            if (now < old || away(x - cx, y - cy, z - cz) >= 17 || j >= list.length - 6) continue;
            int at = x - cx + 32 + (y - cy + 32 << 6) + (z - cz + 32 << 12);
            if (light(w, type, sky, x - 1, y, z) < now) list[j++] = at - 1;
            if (light(w, type, sky, x + 1, y, z) < now) list[j++] = at + 1;
            if (light(w, type, sky, x, y - 1, z) < now) list[j++] = at - (1 << 6);
            if (light(w, type, sky, x, y + 1, z) < now) list[j++] = at + (1 << 6);
            if (light(w, type, sky, x, y, z - 1) < now) list[j++] = at - (1 << 12);
            if (light(w, type, sky, x, y, z + 1) < now) list[j++] = at + (1 << 12);
        }
    }

    // ---------------------------------------------------------------- World.notifyLightSet: which pieces to redraw

    /**
     * Every block whose light changes tells the renderer to rebuild the render chunks it touches, thousands of times for
     * the same few. Nothing is rebuilt in the middle of a check, so once each is enough.
     */
    private static final long[] told = new long[1024];
    private static long round = 1;
    /** Inside {@link #recheck}: all its checks are one round. */
    private static boolean many;
    /** Only the renderer listens to this world (no mod). */
    private static boolean alone;

    private static void startRound(World w) {
        if (++round >= 1L << 11) {
            round = 1;
            Arrays.fill(told, 0L);
        }
        alone = alone(w);
    }

    private static boolean alone(World w) {
        List<IWorldAccess> l = ((Access) w).fzhud$listeners();
        return l.size() == 1 && l.get(0).getClass() == RenderGlobal.class;
    }

    private static void tell(World w, int x, int y, int z) {
        if (alone && toldAlready(x, y, z)) return;
        w.notifyLightSet(new BlockPos(x, y, z));
    }

    /** True: in this round the renderer was already told about exactly the render chunks around this block. */
    private static boolean toldAlready(int x, int y, int z) {
        // a block on the edge of a render chunk also touches the next one
        int edges = side(x) * 9 + side(y) * 3 + side(z);   // 0 - 26
        long key = (long) (x >> 4 & 0x1FFFFF) << 21 | z >> 4 & 0x1FFFFF;
        key = (key << 5 | y >> 4 & 31) << 5 | edges;       // 21 + 21 + 5 + 5 = 52 bits
        int at = ((x >> 4) * 31 + (z >> 4) * 17 + (y >> 4)) * 27 + edges & told.length - 1;
        long mark = key << 11 | round;
        if (told[at] == mark) return true;
        told[at] = mark;
        return false;
    }

    private static int side(int v) {
        int i = v & 15;
        return i == 0 ? 0 : i == 15 ? 2 : 1;
    }

    // ---------------------------------------------------------------- Chunk.enqueueRelightChecks

    /** The chunk and those around it (dx, dz from -2 to 2). */
    private static final Chunk[] around = new Chunk[25];

    /** Can {@link #recheck} do this chunk (else the game does it as always)? */
    public static boolean canRecheck(World w, Chunk c) {
        return on(w) && !working && !c.isEmpty() && Math.abs(c.xPosition) < EDGE >> 4 && Math.abs(c.zPosition) < EDGE >> 4
                && w.getChunkFromChunkCoords(c.xPosition, c.zPosition) == c;
    }

    /**
     * The next 8 columns of 16 blocks of this chunk, like the game does it: for every block of air, light sources next to it are
     * checked, then the air itself. World.checkLight is only called where the light is not what it should be.
     */
    public static int recheck(World w, Chunk c, int at) {
        startRound(w);
        clear();
        Arrays.fill(around, null);
        many = true;
        try {
            return columns(w, c, at);
        } finally {
            many = false;
            clear();
            Arrays.fill(around, null);
        }
    }

    private static int columns(World w, Chunk c, int at) {
        ExtendedBlockStorage[] own = c.getBlockStorageArray();
        boolean dark = w.provider.getHasNoSky();
        int bx = c.xPosition << 4, bz = c.zPosition << 4;
        for (int n = 0; n < 8 && at < 4096; n++) {
            int sec = at % 16, x = at / 16 % 16, z = at / 256;
            at++;
            boolean edge = x == 0 || x == 15 || z == 0 || z == 15;
            int known = -1;   // are the chunks around this column there? (-1 = not looked yet)
            for (int i = 0; i < 16; i++) {
                ExtendedBlockStorage s = own[sec];
                Block b = null;
                if (s == null ? !(edge || i == 0 || i == 15) : (b = s.getBlockByExtId(x, i, z)).getMaterial() != Material.air) continue;
                int y = sec << 4 | i;
                for (int d = 0; d < 6; d++) {
                    int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                    if (ny < 0 || ny > 255) continue;
                    ExtendedBlockStorage q = near(w, c, nx >> 4, nz >> 4).getBlockStorageArray()[ny >> 4];
                    if (q != null && q.getBlockByExtId(nx & 15, ny & 15, nz & 15).getLightValue() > 0) {
                        w.checkLight(new BlockPos(bx + nx, ny, bz + nz));
                    }
                }
                if (known < 0) known = area(w, c, x, z) ? 1 : 0;
                if (known == 0) continue;   // the game's check gives up here as well
                if (b != null && b != Blocks.air || !dark && wrong(w, c, EnumSkyBlock.SKY, x, y, z, false)
                        || wrong(w, c, EnumSkyBlock.BLOCK, x, y, z, dark)) {
                    w.checkLight(new BlockPos(bx + x, y, bz + z));
                }
            }
        }
        return at;
    }

    private static Chunk near(World w, Chunk c, int dx, int dz) {
        if (dx == 0 && dz == 0) return c;
        int i = (dx + 2) * 5 + dz + 2;
        Chunk o = around[i];
        if (o == null) around[i] = o = w.getChunkFromChunkCoords(c.xPosition + dx, c.zPosition + dz);
        return o;
    }

    /** World.isAreaLoaded(pos, 17, false) for a block of this chunk. */
    private static boolean area(World w, Chunk c, int x, int z) {
        for (int dx = x - 17 >> 4; dx <= x + 17 >> 4; dx++) {
            for (int dz = z - 17 >> 4; dz <= z + 17 >> 4; dz++) {
                if (!w.getChunkProvider().chunkExists(c.xPosition + dx, c.zPosition + dz) || near(w, c, dx, dz).isEmpty()) return false;
            }
        }
        return true;
    }

    /** Is the stored light of this block of air another one than its neighbours give it? */
    private static boolean wrong(World w, Chunk c, EnumSkyBlock type, int x, int y, int z, boolean dark) {
        int is = stored(c, type, x, y, z, dark);
        if (type == EnumSkyBlock.SKY && y >= c.getHeightMap()[z << 4 | x]) return is != 15;
        int best = 0;
        for (int d = 0; d < 6; d++) {
            int nx = x + DX[d], ny = Math.max(0, y + DY[d]), nz = z + DZ[d];
            int l = ny > 255 ? type.defaultLightValue : stored(near(w, c, nx >> 4, nz >> 4), type, nx & 15, ny, nz & 15, dark);
            if (l - 1 > best) best = l - 1;
        }
        return is != best;
    }

    /** Chunk.getLightFor. */
    private static int stored(Chunk c, EnumSkyBlock type, int x, int y, int z, boolean dark) {
        ExtendedBlockStorage s = c.getBlockStorageArray()[y >> 4];
        if (s == null) return y >= c.getHeightMap()[z << 4 | x] ? type.defaultLightValue : 0;
        if (type == EnumSkyBlock.SKY) return dark ? 0 : s.getExtSkylightValue(x, y & 15, z);
        return s.getExtBlocklightValue(x, y & 15, z);
    }

    // ---------------------------------------------------------------- Chunk.generateSkylightMap, Chunk.generateHeightMap

    /** Can {@link #heights} do it? Not when a mod listens for every single block of the world. */
    public static boolean canHeights(World w, Chunk c) {
        return on(w) && alone(w) && Math.abs(c.xPosition) < EDGE >> 4 && Math.abs(c.zPosition) < EDGE >> 4;
    }

    private static int opacity(World w, Chunk c, ExtendedBlockStorage s, int x, int y, int z) {
        Block b = s.getBlockByExtId(x, y & 15, z);
        if (b == Blocks.air) return 0;
        return BY_PLACE.get(b.getClass()) ? b.getLightOpacity(w, new BlockPos((c.xPosition << 4) + x, y, (c.zPosition << 4) + z)) : b.getLightOpacity();
    }

    /**
     * The highest block of every column that takes light, and (if {@code sky}) the light of the sky from above down to
     * where it ends. The game asks block by block, 256 times from the top of the highest section; here a section that
     * is not there or holds only air is one step. Returns the lowest of the heights (Chunk.heightMapMinimum).
     */
    public static int heights(World w, Chunk c, int[] heightMap, int[] rain, boolean sky) {
        ExtendedBlockStorage[] s = c.getBlockStorageArray();
        Arrays.fill(rain, -999);
        int top = 15;
        while (top > 0 && s[top] == null) top--;
        int lowest = Integer.MAX_VALUE;
        // per section: which render chunks around it have to hear of new light (27 places, see side())
        int[] marks = sky ? new int[16] : null;
        // sections of air with nothing above them: all of it is sky
        int from = top;
        while (from >= 0 && (s[from] == null || s[from].isEmpty())) {
            if (sky && s[from] != null && from > 0) {
                Arrays.fill(s[from].getSkylightArray().getData(), (byte) 0xFF);
                marks[from] = (1 << 27) - 1;
            }
            if (from == 0) break;
            from--;
        }
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int left = 15;          // the light that is left
                boolean found = false;  // the highest block that takes light
                down:
                for (int sec = from; sec >= 0; sec--) {
                    ExtendedBlockStorage q = s[sec];
                    if (q == null) {
                        if (left != 15) break;   // below a block, 16 blocks of air: nothing is left
                        continue;
                    }
                    boolean air = q.isEmpty();
                    for (int i = 15; i >= 0; i--) {
                        int y = sec << 4 | i;
                        int loss = air ? 0 : opacity(w, c, q, x, y, z);
                        if (loss != 0 && !found) {
                            found = true;
                            heightMap[z << 4 | x] = y + 1;
                            if (y + 1 < lowest) lowest = y + 1;
                            if (!sky) break down;
                        }
                        if (!sky || y == 0) continue;   // (the game's loop ends above the lowest block)
                        if (loss == 0 && left != 15) loss = 1;
                        left -= loss;
                        if (left <= 0) break down;
                        q.setExtSkylightValue(x, i, z, left);
                        marks[sec] |= 1 << side(x) * 9 + side(i) * 3 + side(z);
                    }
                }
            }
        }
        if (sky) {
            int bx = c.xPosition << 4, bz = c.zPosition << 4;
            for (int sec = 0; sec <= top; sec++) {
                for (int m = marks[sec]; m != 0; m &= m - 1) {
                    int e = Integer.numberOfTrailingZeros(m);
                    int x = bx + PLACE[e / 9], y = (sec << 4) + PLACE[e / 3 % 3], z = bz + PLACE[e % 3];
                    if (!working || !toldAlready(x, y, z)) w.notifyLightSet(new BlockPos(x, y, z));
                }
            }
        }
        return lowest;
    }

    /** A block for every {@link #side}. */
    private static final int[] PLACE = {0, 7, 15};

    // ---------------------------------------------------------------- World.setActivePlayerChunksAndCheckLight

    private static boolean[] marks = new boolean[0];

    /**
     * Adds the chunks within {@code r} of every player to the set, each chunk once. False = not done (players too far
     * apart for one small map): the game does it its own way.
     */
    public static boolean activeChunks(World w, List<EntityPlayer> players, int r, Set<ChunkCoordIntPair> into) {
        if (!on(w) || r < 0 || r > 64) return false;
        int n = players.size();
        if (n == 0) return true;
        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1;
        for (int i = 0; i < n; i++) {
            EntityPlayer p = players.get(i);
            int x = MathHelper.floor_double(p.posX / 16.0D), z = MathHelper.floor_double(p.posZ / 16.0D);
            x0 = Math.min(x0, x);
            z0 = Math.min(z0, z);
            x1 = Math.max(x1, x);
            z1 = Math.max(z1, z);
        }
        long width = (long) x1 - x0 + 1 + 2 * r, height = (long) z1 - z0 + 1 + 2 * r;
        if (width > 512 || height > 512) return false;
        int wd = (int) width, hg = (int) height;
        if (marks.length < wd * hg) marks = new boolean[wd * hg];
        else Arrays.fill(marks, 0, wd * hg, false);
        int side = 2 * r + 1;
        for (int i = 0; i < n; i++) {
            EntityPlayer p = players.get(i);
            int x = MathHelper.floor_double(p.posX / 16.0D) - x0, z = MathHelper.floor_double(p.posZ / 16.0D) - z0;
            for (int row = x; row < x + side; row++) Arrays.fill(marks, row * hg + z, row * hg + z + side, true);
        }
        for (int x = 0; x < wd; x++) {
            for (int z = 0; z < hg; z++) {
                if (marks[x * hg + z]) into.add(new ChunkCoordIntPair(x + x0 - r, z + z0 - r));
            }
        }
        return true;
    }
}
