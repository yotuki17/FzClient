package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.stats.Tags;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S0CPacketSpawnPlayer;
import net.minecraft.network.play.server.S13PacketDestroyEntities;
import net.minecraft.network.play.server.S38PacketPlayerListItem;
import net.minecraft.scoreboard.IScoreObjectiveCriteria;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.ServerConfigurationManager;
import net.minecraft.util.ChatComponentText;

import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dev check (-Dfzclient.uitest=lobbyhitch): a crowded Hypixel Bed Wars lobby in singleplayer, to find what in
 * FzClient makes such a lobby stall. Nothing reaches the internet: every proxy the game can use (the JVM default, the
 * one Minecraft gives skin downloads and the one authlib uses for Mojang) points at a local stand-in that serves
 * made-up skins for textures.minecraft.net and refuses everything else (refused hosts are counted, never the path).
 * The skin cache folder is moved into the test game (the real one lives in the launcher's assets).
 *
 * Scene: the server moves you 0 -> -1 -> 0 (the way Hypixel sends you into a lobby), then a burst like Hypixel's:
 * ~110 tab entries (rank teams, skins that download with a little delay, a few nicks), the players spawned over 3
 * ticks, 30 NPCs, ~220 hologram armor stands, the Mod API location, a sidebar. Then the lobby lives: players walk,
 * one leaves and one joins every 15 ticks, a chat line every 10 ticks (joins, recruit posts, plain chat), latency
 * updates, sidebar updates, and stats arriving a few at a time. Windows: empty / join / crowd / tab / join2 / crowd2;
 * each logs avg / worst frame and frames over 50 ms. -Dfzclient.lhvar: fzoff (every FzClient module off, for the
 * vanilla baseline), sample (a 1 ms sampler of the client thread: where FzClient code spends its time).
 * Settings are changed in memory only and put back before the game closes.
 */
final class LobbyHitchTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String VAR = "," + System.getProperty("fzclient.lhvar", "") + ",";
    /** Fixed so the JVM flags (-Dhttp.proxyHost ... for the time before this class runs) can point here too. */
    static final int GUARD_PORT = 47811;
    private static final int PLAYERS = 110, NPCS = 30, HOLO_GROUPS = 22, HOLO_LINES = 10;

    private static boolean has(String v) { return VAR.contains("," + v + ","); }

    private LobbyHitchTest() {}

    // ================================================================ network guard and the skin stand-in

    static final Map<String, AtomicInteger> refused = new ConcurrentHashMap<String, AtomicInteger>();
    static final AtomicInteger skinsServed = new AtomicInteger(), capesServed = new AtomicInteger();
    private static volatile boolean guarded;

    /** From DevTest's constructor (FzClient's init), before the title screen asks for anything. */
    static void early() {
        if (guarded) return;
        guarded = true;
        try {
            final ServerSocket ss = new ServerSocket();
            ss.bind(new InetSocketAddress("127.0.0.1", GUARD_PORT), 64);
            Thread t = new Thread(() -> {
                while (true) {
                    try {
                        final Socket s = ss.accept();
                        Thread h = new Thread(() -> serve(s), "FzClient-LobbyNet");
                        h.setDaemon(true);
                        h.start();
                    } catch (Throwable e) {
                        return;
                    }
                }
            }, "FzClient-LobbyNetAccept");
            t.setDaemon(true);
            t.start();
        } catch (Throwable e) {
            LOG.error("lobbyhitch: the local stand-in could not start", e);
        }
        final Proxy http = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", GUARD_PORT));
        final Proxy socks = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", GUARD_PORT));
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                if (host.equals("localhost") || host.startsWith("127.") || host.equals("[::1]") || host.equals("::1")) {
                    return Collections.singletonList(Proxy.NO_PROXY);
                }
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                return Collections.singletonList(scheme.startsWith("http") ? http : socks);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, java.io.IOException ioe) { }
        });
        Minecraft mc = Minecraft.getMinecraft();
        // skin downloads use Minecraft's own proxy (normally none: straight to textures.minecraft.net)
        setField(Minecraft.class, mc, Proxy.class, http, "proxy", "field_110453_aa");
        // authlib (Mojang session server: profiles, skins of players not in the tab list)
        try {
            Object auth = mc.getSessionService().getClass().getMethod("getAuthenticationService").invoke(mc.getSessionService());
            Class<?> c = auth.getClass();
            while (c != null && !c.getSimpleName().equals("HttpAuthenticationService")) c = c.getSuperclass();
            if (c != null) setField(c, auth, Proxy.class, http, "proxy");
            else LOG.warn("lobbyhitch: no HttpAuthenticationService");
        } catch (Throwable e) {
            LOG.warn("lobbyhitch: authlib proxy not set: " + e);
        }
        // the skin cache: into the test game, not the launcher's shared assets
        File cache = new File(mc.mcDataDir, "lobbyhitch-skins");
        deleteTree(cache);
        cache.mkdirs();
        setField(net.minecraft.client.resources.SkinManager.class, mc.getSkinManager(), File.class, cache);
        LOG.info("lobbyhitch: network guard on (local stand-in at " + GUARD_PORT + "), skin cache " + cache.getName());
    }

    private static void setField(Class<?> owner, Object target, Class<?> type, Object value, String... names) {
        try {
            Field f = null;
            for (Field x : owner.getDeclaredFields()) {
                if (Modifier.isStatic(x.getModifiers()) || x.getType() != type) continue;
                if (names.length == 0 || Arrays.asList(names).contains(x.getName())) { f = x; break; }
            }
            if (f == null) { LOG.warn("lobbyhitch: no " + type.getSimpleName() + " field in " + owner.getSimpleName()); return; }
            f.setAccessible(true);
            Field mods = Field.class.getDeclaredField("modifiers");
            mods.setAccessible(true);
            mods.setInt(f, f.getModifiers() & ~Modifier.FINAL);
            f.set(target, value);
        } catch (Throwable e) {
            LOG.warn("lobbyhitch: could not set " + owner.getSimpleName() + "." + type.getSimpleName() + ": " + e);
        }
    }

    private static void deleteTree(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File x : in) deleteTree(x);
        f.delete();
    }

    /** One connection to the stand-in: a skin for textures.minecraft.net (after a little delay), 403 for anything else. */
    private static void serve(Socket s) {
        try {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            StringBuilder head = new StringBuilder();
            int c, nl = 0;
            while ((c = in.read()) >= 0 && head.length() < 8192) {
                head.append((char) c);
                if (c == '\n') { if (++nl == 2) break; } else if (c != '\r') nl = 0;
            }
            String line = head.length() == 0 ? "" : head.toString().split("\r?\n", 2)[0];
            String[] parts = line.split(" ");
            String target = parts.length > 1 ? parts[1] : "";
            OutputStream out = s.getOutputStream();
            if (parts.length > 1 && "GET".equals(parts[0]) && target.startsWith("http://textures.minecraft.net/texture/")) {
                String hash = target.substring(target.lastIndexOf('/') + 1);
                try { Thread.sleep(40 + (Math.abs(hash.hashCode()) % 160)); } catch (InterruptedException ignored) { }
                byte[] png = skin(hash);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + png.length + "\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.write(png);
                skinsServed.incrementAndGet();
            } else if (parts.length > 1 && "GET".equals(parts[0]) && target.startsWith("http://s.optifine.net/capes/")) {
                // OptiFine capes: about a quarter of the lobby wears one (the rest: 404 like the real server)
                String who = target.substring(target.lastIndexOf('/') + 1);
                if ((who.hashCode() & 3) == 0) {
                    byte[] png = cape(who);
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + png.length + "\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(png);
                    capesServed.incrementAndGet();
                } else {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                }
            } else {
                // only the host is kept: a path or query could hold an API key
                String host = target;
                if (host.startsWith("http://") || host.startsWith("https://")) host = host.substring(host.indexOf("//") + 2);
                int slash = host.indexOf('/');
                if (slash >= 0) host = host.substring(0, slash);
                if (host.isEmpty()) host = parts.length > 0 && !parts[0].isEmpty() ? "(non-http)" : "(empty)";
                refused.computeIfAbsent(host, k -> new AtomicInteger()).incrementAndGet();
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            }
            out.flush();
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    /** A made-up 64x32 cape. */
    private static byte[] cape(String who) throws java.io.IOException {
        Random r = new Random(who.hashCode());
        BufferedImage img = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
        int col = 0xFF000000 | r.nextInt(0xFFFFFF);
        for (int y = 0; y < 17; y++) for (int x = 0; x < 22; x++) img.setRGB(x, y, col ^ (r.nextInt(0x10) * 0x010101));
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(img, "png", b);
        return b.toByteArray();
    }

    /** A made-up 64x64 skin, different for every hash. */
    private static byte[] skin(String hash) throws java.io.IOException {
        Random r = new Random(hash.hashCode());
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        int base = 0xFF000000 | r.nextInt(0xFFFFFF), second = 0xFF000000 | r.nextInt(0xFFFFFF);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                int col = (y < 16 ? base : second) ^ (r.nextInt(0x20) * 0x010101);
                boolean overlay = (y < 16 && x >= 32) || (y >= 32 && y < 48) || (y >= 48 && (x < 16 || x >= 48));
                img.setRGB(x, y, overlay && r.nextInt(3) != 0 ? 0 : col);
            }
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(img, "png", b);
        return b.toByteArray();
    }

    // ================================================================ frames

    private static final String[] WINDOWS = {"empty", "join", "crowd", "tab", "join2", "crowd2", "wait"};
    private static int window = -1;
    private static long lastFrame;
    private static final List<Float> frames = new ArrayList<Float>();
    private static int hitchAt;
    private static long buildsAt;
    private static long buildNsAt;
    private static final Map<String, List<float[]>> results = new LinkedHashMap<String, List<float[]>>();

    static void frame(TickEvent.RenderTickEvent e) {
        if (e.phase != TickEvent.Phase.START) return;
        long now = System.nanoTime();
        if (lastFrame != 0 && window >= 0) frames.add((now - lastFrame) / 1e6f);
        lastFrame = now;
    }

    private static void startWindow(int idx) {
        if (window >= 0) endWindow();
        window = idx;
        frames.clear();
        hitchAt = HitchWatch.logged + HitchWatch.suppressed;
        buildsAt = dev3d("devBuilds");
        buildNsAt = dev3d("devBuildNs");
        if (sampler != null) sampler.window = idx;
        LOG.info("lobbyhitch window " + WINDOWS[idx] + " starts (players " + worldPlayers() + ", entities " + worldEntities() + ")");
    }

    private static void endWindow() {
        if (window < 0) return;
        String name = WINDOWS[window];
        int n = frames.size();
        float sum = 0, worst = 0;
        int over50 = 0, over33 = 0, over100 = 0;
        float[] sorted = new float[n];
        for (int i = 0; i < n; i++) {
            float f = frames.get(i);
            sorted[i] = f;
            sum += f;
            worst = Math.max(worst, f);
            if (f > 33.3f) over33++;
            if (f > 50f) over50++;
            if (f > 100f) over100++;
        }
        Arrays.sort(sorted);
        float p99 = n == 0 ? 0 : sorted[Math.min(n - 1, (int) (n * 0.99))];
        float avg = n == 0 ? 0 : sum / n;
        int hitches = HitchWatch.logged + HitchWatch.suppressed - hitchAt;
        LOG.info(String.format(Locale.ROOT, "lobbyhitch RESULT %-6s frames=%d avg=%.2f ms p99=%.1f ms worst=%.1f ms >33ms=%d >50ms=%d >100ms=%d hitchlog=%d 3d-builds=%d (%.0f ms) (players %d, entities %d)",
                name, n, avg, p99, worst, over33, over50, over100, hitches, dev3d("devBuilds") - buildsAt,
                (dev3d("devBuildNs") - buildNsAt) / 1e6, worldPlayers(), worldEntities()));
        List<float[]> l = results.get(name);
        if (l == null) results.put(name, l = new ArrayList<float[]>());
        l.add(new float[]{avg, worst, over50, n});
        window = -1;
        if (sampler != null) sampler.window = -1;
    }

    /** SkinLayers3D's build counters (by name: a build without them reads -1). */
    private static long dev3d(String name) {
        try {
            Field f = Class.forName("dev.fzkc.fzhud.cosmetic.SkinLayers3D").getField(name);
            return ((Number) f.get(null)).longValue();
        } catch (Throwable e) {
            return -1;
        }
    }

    private static int worldPlayers() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.theWorld == null ? 0 : mc.theWorld.playerEntities.size();
    }

    private static int worldEntities() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.theWorld == null ? 0 : mc.theWorld.loadedEntityList.size();
    }

    // ================================================================ the scene

    private static final class Fake {
        final UUID id;
        final String name;
        final String team;
        final boolean npc;
        int entityId;
        double x, z, tx, tz;
        float yaw;
        String skinHash;

        Fake(UUID id, String name, String team, boolean npc) {
            this.id = id;
            this.name = name;
            this.team = team;
            this.npc = npc;
        }
    }

    private static final Random rnd = new Random(4242);
    private static final List<Fake> lobby = new ArrayList<Fake>();
    private static final List<Fake> gone = new ArrayList<Fake>();
    private static final List<Fake> waitingStats = new ArrayList<Fake>();
    private static int nextEntity = 50000, nameSeq;
    private static double cx, cy, cz;
    private static String me;
    private static Object worldBefore;
    private static int swapTick = -1, burstTick = -1, swaps;
    private static final int[] SWAP_AT = {200, 0};
    private static int crowdStart, tabStart, join2Start;
    private static boolean done;

    // team id -> prefix (Hypixel-like ranks), NPC team hides its name tag
    private static final String[][] RANKS = {
            {"r0mvppp", "§6[MVP§0++§6] "}, {"r1mvpp", "§b[MVP§c+§b] "}, {"r2mvp", "§b[MVP] "}, {"r3vipp", "§a[VIP§6+§a] "},
            {"r4vip", "§a[VIP] "}, {"r5none", "§7"}, {"r6none", "§7"}, {"r7none", "§7"}};

    static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("lobbyhitch FAIL (exception)", t);
            finish(mc);
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        if (done) return;
        for (int k = 0; k < 20 && !skinQueue.isEmpty(); k++) skinQueue.poll().run();
        if (w == 20) setup(mc);
        if (w > 20 && mc.currentScreen != null && !(mc.currentScreen instanceof net.minecraft.client.gui.GuiDownloadTerrain)) mc.displayGuiScreen(null);
        if (w == 40) startWindow(0);
        if (w == SWAP_AT[0]) swap(mc, w);
        if (swapTick > 0 && mc.theWorld != worldBefore && mc.theWorld.provider.getDimensionId() == 0 && burstTick < 0) {   // the second Respawn (back in 0)
            burstTick = w;
            LOG.info("lobbyhitch: new world " + (w - swapTick) + " ticks after the move");
        }
        if (burstTick > 0 && swaps == 3) {
            waiting(mc, w - burstTick);
            return;
        }
        if (burstTick > 0) {
            int b = w - burstTick;
            if (b == 1) { locate(); burstTab(mc); }
            if (b >= 2 && b <= 4) burstSpawn(mc, b - 2);
            if (b == 3) holograms(mc);
            if (b == 5) sidebar(mc);
            if (b > 5) live(mc, w, b);
            if (b == 100) startWindow(swaps == 1 ? 2 : 5);   // join window over: the steady crowd
            if (swaps == 1 && b == 100 + 400) startWindow(3);
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), window == 3);
            if (swaps == 1 && b == 100 + 400 + 100) {
                startWindow(4);
                swap(mc, w);
            }
            if (swaps == 2 && b == 100 + 300) {
                startWindow(6);   // a Bed Wars waiting lobby next
                swap(mc, w);
            }
        }
    }

    private static void setup(Minecraft mc) {
        me = mc.thePlayer.getName();
        cx = mc.thePlayer.posX;
        cy = mc.thePlayer.posY;
        cz = mc.thePlayer.posZ;
        // every FzClient module at its defaults (the test game's own choices kept aside), the lobby features on
        for (Module m : Modules.FEATURES) {
            savedOn.put(m, m.enabled);
            for (Setting s : m.settings) saved.put(s, s.save());
            for (Setting s : m.settings) s.reset();
            m.enabled = m.defaultEnabled;
        }
        for (Module m : new Module[]{Modules.stats, Modules.watchlist, Modules.levelheadMod, Modules.cheatDetect, Modules.partyDetect,
                Modules.nametags, Modules.recruit, Modules.hypixel, Modules.optimize, Modules.cosmetics, Modules.skinLayers}) m.enabled = true;
        Modules.statsTabLobby.value = true;
        Modules.recruitOn.value = true;
        Modules.statsWsEstimate.value = false;
        Modules.optHitchLog.value = true;
        Modules.optHitchMs.set(50);
        Modules.optBgFps.value = false;   // the test window is not in front: no background FPS cap
        if (has("fzoff")) {
            for (Module m : Modules.FEATURES) if (m != Modules.optimize && m.toggleable) m.enabled = false;
        }
        limitBefore = mc.gameSettings.limitFramerate;
        vsyncBefore = mc.gameSettings.enableVsync;
        mc.gameSettings.limitFramerate = 260;
        mc.gameSettings.enableVsync = false;
        org.lwjgl.opengl.Display.setVSyncEnabled(false);
        StatsApi.devOffline = true;
        Tags.devFixed = new ConcurrentHashMap<UUID, List<Tags.Tag>>();
        dev.fzkc.fzhud.chat.RecruitPickup.devSend = s -> recruitSent.incrementAndGet();
        dev.fzkc.fzhud.stats.PartyCallout.devSend = s -> { };
        serverBefore = mc.getCurrentServerData();
        mc.setServerData(new net.minecraft.client.multiplayer.ServerData("Hypixel", "mc.hypixel.net", false));
        if (has("sample")) {
            sampler = new Sampler(Thread.currentThread());
            sampler.start();
        }
        LOG.info("lobbyhitch setup: " + (has("fzoff") ? "every FzClient module off" : "FzClient defaults + lobby features on")
                + (sampler != null ? ", sampler on" : ""));
    }

    private static final Map<Setting, JsonElement> saved = new IdentityHashMap<Setting, JsonElement>();
    private static final Map<Module, Boolean> savedOn = new IdentityHashMap<Module, Boolean>();
    private static net.minecraft.client.multiplayer.ServerData serverBefore;
    private static int limitBefore;
    private static boolean vsyncBefore;
    private static final AtomicInteger recruitSent = new AtomicInteger();

    /** Hypixel's Mod API says: Bed Wars lobby (what the hypixel_mod_api mod would report). */
    // ---------------------------------------------------------------- the waiting lobby (Bed Wars fours)

    private static final String[] WAIT_SIDE = {"§712/22/26  §8m45C", " ", "Map: §aLighthouse", "Players: §a1/16", "  ", "Waiting...", "   ",
            "Mode: §a4v4v4v4", "Version: §7v1.9", "    ", "§ewww.hypixel.net"};
    private static int waitPlayers;

    /**
     * After the main lobby: a Bed Wars waiting lobby. Players come in groups of 1-4 (parties arrive within a few
     * ms of each other) with "has joined (n/16)!", the sidebar counts them, two of them are nicks, one carries a
     * tag; then the countdown. Party Detector, Tag Alert, the party check and the chat stats all look at this.
     */
    private static void waiting(Minecraft mc, int b) throws Exception {
        if (b == 1) {
            try {
                Class<?> c = Class.forName("dev.fzkc.fzhud.stats.ModApiLocation");
                set(c, "type", "BEDWARS");
                set(c, "mode", "BEDWARS_FOUR_FOUR");
                set(c, "lobbyName", null);
                set(c, "map", "Lighthouse");
                set(c, "at", System.currentTimeMillis());
            } catch (Throwable e) {
                LOG.warn("lobbyhitch: no Mod API location: " + e);
            }
            Scoreboard sb = mc.theWorld.getScoreboard();
            side = sb.addScoreObjective("lhwait", IScoreObjectiveCriteria.DUMMY);
            side.setDisplayName("§e§lBED WARS");
            sb.setObjectiveInDisplaySlot(1, side);
            for (int i = 0; i < WAIT_SIDE.length; i++) sb.getValueFromObjective(WAIT_SIDE[i], side).setScorePoints(WAIT_SIDE.length - i);
            lastTokens = WAIT_SIDE[3];
            waitPlayers = 1;
            chat("§7" + me + " §ehas joined (§b1§e/§b16§e)!");
        }
        if (b >= 10 && b % 12 == 0 && waitPlayers < 16) {
            int group = Math.min(16 - waitPlayers, 1 + rnd.nextInt(rnd.nextInt(3) == 0 ? 4 : 2));
            List<Fake> add = new ArrayList<Fake>();
            for (int i = 0; i < group; i++) {
                Fake f = newPlayer(false);
                if (waitPlayers + i == 5 || waitPlayers + i == 11) f = new Fake(uuid(1), name(), f.team, false);   // nicks
                f.skinHash = Long.toHexString(rnd.nextLong()) + "w";
                f.x = cx + (rnd.nextDouble() - 0.5) * 10;
                f.z = cz + (rnd.nextDouble() - 0.5) * 10;
                f.tx = f.x;
                f.tz = f.z;
                f.entityId = nextEntity++;
                add.add(f);
            }
            tabAdd(mc, add);
            for (Fake f : add) {
                spawn(mc, f);
                lobby.add(f);
                waitPlayers++;
                if (waitPlayers == 7) Tags.devFixed.put(f.id, new ArrayList<Tags.Tag>(Collections.singletonList(Tags.devTag("Dev", "§8[§4BC§8]", "§4§lBlatant§r §7(test)"))));
                if (f.id.version() == 4) waitingStats.add(f);
                chat("§7" + f.name + " §ehas joined (§b" + waitPlayers + "§e/§b16§e)!");
            }
            Scoreboard sb = mc.theWorld.getScoreboard();
            sb.removeObjectiveFromEntity(lastTokens, side);
            lastTokens = "Players: §a" + waitPlayers + "/16";
            sb.getValueFromObjective(lastTokens, side).setScorePoints(WAIT_SIDE.length - 3);
        }
        if (b > 5) live(mc, -1, -b);   // walking, stats arriving (no churn: negative b)
        if (b % 10 == 5 && !lobby.isEmpty()) {
            Fake f = lobby.get(rnd.nextInt(lobby.size()));
            chat("§7" + f.name + "§7: " + TALK[rnd.nextInt(TALK.length)]);
        }
        if (waitPlayers >= 16 && b % 20 == 0 && b >= 260 && b <= 340) {
            int left = (360 - b) / 20;
            chat("§eThe game starts in §c" + left + " §esecond" + (left == 1 ? "" : "s") + "!");
        }
        if (b == 400) {
            endWindow();
            report();
            finish(mc);
        }
    }

    private static void locate() {
        try {
            Class<?> c = Class.forName("dev.fzkc.fzhud.stats.ModApiLocation");
            set(c, "type", "BEDWARS");
            set(c, "mode", null);
            set(c, "lobbyName", "bedwarslobby" + (12 + swaps));
            set(c, "map", null);
            set(c, "at", System.currentTimeMillis());
        } catch (Throwable e) {
            LOG.warn("lobbyhitch: no Mod API location: " + e);
        }
    }

    private static void set(Class<?> c, String name, Object v) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, v);
    }

    // ---------------------------------------------------------------- the move into the lobby

    private static final class NoPortal extends Teleporter {
        NoPortal(WorldServer w) { super(w); }
        @Override public void placeInPortal(Entity e, float yaw) { }
        @Override public boolean placeInExistingPortal(Entity e, float yaw) { return true; }
        @Override public boolean makePortal(Entity e) { return true; }
        @Override public void removeStalePortalLocations(long t) { }
    }

    private static void swap(Minecraft mc, int w) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        if (window == 0) startWindow(1);
        swaps++;
        swapTick = w;
        burstTick = -1;
        worldBefore = mc.theWorld;
        // the proxy takes the old lobby's tab entries away (the new server sends its own)
        for (Fake f : lobby) {
            try { tabRemove(mc, f); } catch (Throwable ignored) { }
        }
        lobby.clear();
        gone.clear();
        waitingStats.clear();
        server.addScheduledTask(() -> {
            ServerConfigurationManager cm = server.getConfigurationManager();
            EntityPlayerMP p = cm.getPlayerByUsername(me);
            if (p == null) return;
            cm.transferPlayerToDimension(p, -1, new NoPortal(server.worldServerForDimension(-1)));
            cm.transferPlayerToDimension(p, 0, new NoPortal(server.worldServerForDimension(0)));
        });
        LOG.info("lobbyhitch: move " + swaps + " into the lobby");
    }

    // ---------------------------------------------------------------- the burst

    private static final String[] SYL = {"ka", "ri", "to", "mo", "ne", "zu", "xx", "Dr", "Pro", "Gam", "er", "Ace", "Neo", "lyn", "vex", "Kai",
            "Sky", "_", "Fox", "Owl", "ix", "Bo", "Hy", "pe", "Max", "Leo", "qu", "ent", "Zed", "Ray"};

    private static String name() {
        StringBuilder b = new StringBuilder();
        int parts = 2 + rnd.nextInt(3);
        for (int i = 0; i < parts; i++) b.append(SYL[rnd.nextInt(SYL.length)]);
        if (rnd.nextInt(3) == 0) b.append(rnd.nextInt(1000));
        b.append(Integer.toString(nameSeq++ % 36, 36));
        String s = b.toString();
        return s.length() > 16 ? s.substring(0, 16) : s;
    }

    private static UUID uuid(int version) {
        long hi = (rnd.nextLong() & ~0xF000L) | ((long) version << 12);
        long lo = (rnd.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(hi, lo);
    }

    private static Fake newPlayer(boolean npc) {
        Fake f;
        if (npc) {
            f = new Fake(uuid(2), Long.toString(rnd.nextLong() & 0xFFFFFFFFFFL, 36), "npc", true);
        } else {
            boolean nick = rnd.nextInt(25) == 0;
            f = new Fake(uuid(nick ? 1 : 4), name(), RANKS[rnd.nextInt(RANKS.length)][0], false);
        }
        f.skinHash = Long.toHexString(rnd.nextLong()) + Long.toHexString(rnd.nextLong()) + Integer.toHexString(swaps);
        double a = rnd.nextDouble() * Math.PI * 2, r = 3 + rnd.nextDouble() * (npc ? 20 : 28);
        f.x = cx + Math.cos(a) * r;
        f.z = cz + Math.sin(a) * r;
        f.tx = f.x;
        f.tz = f.z;
        f.yaw = rnd.nextFloat() * 360;
        f.entityId = nextEntity++;
        return f;
    }

    private static void burstTab(Minecraft mc) throws Exception {
        Scoreboard sb = mc.theWorld.getScoreboard();
        for (String[] r : RANKS) team(sb, r[0], r[1]);
        ScorePlayerTeam npc = team(sb, "npc", "§8[NPC] ");
        npc.setNameTagVisibility(net.minecraft.scoreboard.Team.EnumVisible.NEVER);
        List<Fake> add = new ArrayList<Fake>();
        for (int i = 0; i < PLAYERS; i++) add.add(newPlayer(false));
        for (int i = 0; i < NPCS; i++) add.add(newPlayer(true));
        tabAdd(mc, add);
        for (Fake f : add) {
            sb.addPlayerToTeam(f.name, f.team);
            lobby.add(f);
            if (!f.npc) waitingStats.add(f);
        }
        Collections.shuffle(waitingStats, rnd);
        // Hypixel's tab header and footer
        net.minecraft.network.play.server.S47PacketPlayerListHeaderFooter hf = new net.minecraft.network.play.server.S47PacketPlayerListHeaderFooter(
                new ChatComponentText("§bYou are playing on §e§lMC.HYPIXEL.NET"));
        try {
            for (Field foot : hf.getClass().getDeclaredFields()) {
                if (foot.getType() != net.minecraft.util.IChatComponent.class) continue;
                foot.setAccessible(true);
                if (foot.get(hf) == null) foot.set(hf, new ChatComponentText("§aRanks, Boosters & MORE! §c§lSTORE.HYPIXEL.NET"));
            }
        } catch (Throwable ignored) { }
        mc.getNetHandler().handlePlayerListHeaderFooter(hf);
        for (int i = 0; i < 6; i++) chat("§6[MVP§0++§6] " + add.get(i).name + " §6joined the lobby!");
        LOG.info("lobbyhitch: tab burst " + add.size() + " entries (" + mc.getNetHandler().getPlayerInfoMap().size() + " in the tab list)");
    }

    private static ScorePlayerTeam team(Scoreboard sb, String id, String prefix) {
        ScorePlayerTeam t = sb.getTeam(id);
        if (t == null) t = sb.createTeam(id);
        t.setNamePrefix(prefix);
        return t;
    }

    /** S38 ADD_PLAYER for these players in one packet, each with a (unsigned) textures property like Hypixel's. */
    private static void tabAdd(Minecraft mc, List<Fake> list) throws Exception {
        PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
        buf.writeVarIntToBuffer(0);
        buf.writeVarIntToBuffer(list.size());
        for (Fake f : list) {
            buf.writeUuid(f.id);
            buf.writeString(f.name);
            buf.writeVarIntToBuffer(1);
            buf.writeString("textures");
            String json = "{\"timestamp\":" + System.currentTimeMillis() + ",\"profileId\":\"" + f.id.toString().replace("-", "")
                    + "\",\"profileName\":\"" + f.name + "\",\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + f.skinHash + "\"}}}";
            buf.writeString(Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)));
            buf.writeBoolean(false);
            buf.writeVarIntToBuffer(0);
            buf.writeVarIntToBuffer(f.npc ? 0 : 20 + rnd.nextInt(180));
            buf.writeBoolean(false);
        }
        S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
        pkt.readPacketData(buf);
        NetHandlerPlayClient nh = mc.getNetHandler();
        nh.handlePlayerListItem(pkt);
        // the skin: what vanilla does once Mojang's signature checks out (ours carry none, so do it by hand)
        Field loc = skinField();
        Field loaded = net.minecraftforge.fml.relauncher.ReflectionHelper.findField(NetworkPlayerInfo.class, "playerTexturesLoaded", "field_178864_d");
        for (Fake f : list) {
            NetworkPlayerInfo info = nh.getPlayerInfo(f.id);
            if (info == null) continue;
            loaded.setBoolean(info, true);
            final NetworkPlayerInfo target = info;
            final String url = "http://textures.minecraft.net/texture/" + f.skinHash;
            // vanilla starts these from the skin threads' answers a few at a time, not all in one frame
            skinQueue.add(() -> mc.getSkinManager().loadSkin(new MinecraftProfileTexture(url, null),
                    MinecraftProfileTexture.Type.SKIN, (type, location, texture) -> {
                        try { loc.set(target, location); } catch (Throwable ignored) { }
                    }));
        }
    }

    private static final java.util.ArrayDeque<Runnable> skinQueue = new java.util.ArrayDeque<Runnable>();

    private static Field skinFieldCache;

    private static Field skinField() {
        if (skinFieldCache == null) skinFieldCache = net.minecraftforge.fml.relauncher.ReflectionHelper.findField(NetworkPlayerInfo.class, "locationSkin", "field_178865_e");
        return skinFieldCache;
    }

    private static void tabRemove(Minecraft mc, Fake f) throws Exception {
        PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
        buf.writeVarIntToBuffer(4);
        buf.writeVarIntToBuffer(1);
        buf.writeUuid(f.id);
        S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
        pkt.readPacketData(buf);
        mc.getNetHandler().handlePlayerListItem(pkt);
    }

    private static void tabLatency(Minecraft mc) throws Exception {
        PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
        buf.writeVarIntToBuffer(2);
        List<Fake> l = new ArrayList<Fake>();
        for (Fake f : lobby) if (!f.npc) l.add(f);
        buf.writeVarIntToBuffer(l.size());
        for (Fake f : l) {
            buf.writeUuid(f.id);
            buf.writeVarIntToBuffer(20 + rnd.nextInt(180));
        }
        S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
        pkt.readPacketData(buf);
        mc.getNetHandler().handlePlayerListItem(pkt);
    }

    /** S0C spawn, a third of the lobby per tick. */
    private static void burstSpawn(Minecraft mc, int part) throws Exception {
        int n = lobby.size();
        for (int i = part * n / 3; i < (part + 1) * n / 3; i++) spawn(mc, lobby.get(i));
    }

    private static void spawn(Minecraft mc, Fake f) throws Exception {
        PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
        buf.writeVarIntToBuffer(f.entityId);
        buf.writeUuid(f.id);
        buf.writeInt((int) Math.floor(f.x * 32));
        buf.writeInt((int) Math.floor(cy * 32));
        buf.writeInt((int) Math.floor(f.z * 32));
        buf.writeByte((byte) (f.yaw * 256 / 360));
        buf.writeByte(0);
        buf.writeShort(f.npc || rnd.nextInt(3) != 0 ? 0 : 345);   // some hold the compass (game menu)
        buf.writeByte((0 << 5) | 10);   // skin layers: all shown
        buf.writeByte(0x7F);
        buf.writeByte((3 << 5) | 6);   // health
        buf.writeFloat(20f);
        buf.writeByte(127);
        S0CPacketSpawnPlayer pkt = new S0CPacketSpawnPlayer();
        pkt.readPacketData(buf);
        mc.getNetHandler().handleSpawnPlayer(pkt);
    }

    /** -Dfzclient.lhvar=props: 240 item frames, 120 signs, 60 heads and 40 chests around you (client only). */
    private static void props(Minecraft mc) {
        net.minecraft.item.Item[] items = {net.minecraft.init.Items.diamond_sword, net.minecraft.init.Items.bed, net.minecraft.init.Items.compass,
                net.minecraft.init.Items.painting, net.minecraft.init.Items.golden_apple};
        int x0 = (int) Math.floor(cx), y0 = (int) Math.floor(cy), z0 = (int) Math.floor(cz);
        for (int i = 0; i < 240; i++) {   // four walls of frames, 20 x 3 each
            int side = i % 4, col = (i / 4) % 20 - 10, row = i / 80;
            net.minecraft.util.EnumFacing f = net.minecraft.util.EnumFacing.getHorizontal(side);
            net.minecraft.util.BlockPos p = new net.minecraft.util.BlockPos(x0, y0 + 1 + row, z0).offset(f.getOpposite(), 14).offset(f.rotateY(), col);
            mc.theWorld.setBlockState(p.offset(f.getOpposite()), net.minecraft.init.Blocks.stone.getDefaultState());
            net.minecraft.entity.item.EntityItemFrame e = new net.minecraft.entity.item.EntityItemFrame(mc.theWorld, p, f);
            e.setDisplayedItem(new net.minecraft.item.ItemStack(items[i % items.length]));
            mc.theWorld.addEntityToWorld(nextEntity++, e);
        }
        for (int i = 0; i < 220; i++) {
            net.minecraft.util.BlockPos p = new net.minecraft.util.BlockPos(x0 + (i % 22) - 11, y0, z0 + (i / 22) * 2 - 10);
            if (p.distanceSq(x0, y0, z0) < 5) continue;
            net.minecraft.block.Block b = i % 11 < 6 ? net.minecraft.init.Blocks.standing_sign : i % 11 < 9 ? net.minecraft.init.Blocks.skull : net.minecraft.init.Blocks.chest;
            mc.theWorld.setBlockState(p, b.getDefaultState());
            net.minecraft.tileentity.TileEntity te = mc.theWorld.getTileEntity(p);
            if (te instanceof net.minecraft.tileentity.TileEntitySign) {
                for (int l = 0; l < 4; l++) ((net.minecraft.tileentity.TileEntitySign) te).signText[l] = new net.minecraft.util.ChatComponentText("Line " + l + " " + i);
            }
        }
        LOG.info("lobbyhitch props: entities " + mc.theWorld.loadedEntityList.size() + ", tile entities " + mc.theWorld.loadedTileEntityList.size());
    }

    private static void holograms(Minecraft mc) {
        if (has("props")) props(mc);
        String[] boards = {"§e§lBed Wars Level", "§b§lLifetime Wins", "§a§lWeekly Final Kills", "§6§lDaily Wins"};
        for (int g = 0; g < HOLO_GROUPS; g++) {
            double a = g * Math.PI * 2 / HOLO_GROUPS, r = 8 + (g % 3) * 6;
            double x = cx + Math.cos(a) * r, z = cz + Math.sin(a) * r;
            int lines = g < 4 ? HOLO_LINES + 2 : 2 + g % 3;
            for (int l = 0; l < lines; l++) {
                String text = g < 4 ? (l == 0 ? boards[g] : "§e" + l + ". §7" + name() + " §7- §e" + (5000 - l * 123))
                        : l == 0 ? "§bBED WARS" : l == 1 ? "§e§lCLICK TO PLAY" : "§7" + (1000 + rnd.nextInt(9000)) + " Players";
                EntityArmorStand s = new EntityArmorStand(mc.theWorld, x, cy + 2.2 + (lines - l) * 0.27, z);
                s.setInvisible(true);
                s.setCustomNameTag(text);
                s.setAlwaysRenderNameTag(true);
                mc.theWorld.addEntityToWorld(nextEntity++, s);
            }
        }
    }

    private static ScoreObjective side;
    private static final String[] SIDE = {"§712/22/26  §8L12B", " ", "Level: §71,234✫", " ", "Progress: §b4.2k§7/§a5k",
            "§8[§b■■■■■■■§7■■■§8]", "  ", "Tokens: §28,421", "Tickets: §b0", "   ", "Total Kills: §a12,345", "Total Wins: §a1,234", "    ", "§ewww.hypixel.net"};

    private static void sidebar(Minecraft mc) {
        Scoreboard sb = mc.theWorld.getScoreboard();
        side = sb.getObjective("lhside");
        if (side == null) side = sb.addScoreObjective("lhside", IScoreObjectiveCriteria.DUMMY);
        side.setDisplayName("§e§lBED WARS");
        sb.setObjectiveInDisplaySlot(1, side);
        for (int i = 0; i < SIDE.length; i++) sb.getValueFromObjective(SIDE[i], side).setScorePoints(SIDE.length - i);
    }

    // ---------------------------------------------------------------- the living lobby

    private static String lastTokens = "Tokens: §28,421";

    private static void live(Minecraft mc, int w, int b) throws Exception {
        // walking: a new goal now and then, a step towards it every tick (like S15/S17 moves)
        for (Fake f : lobby) {
            if (f.npc) continue;
            Entity e = mc.theWorld.getEntityByID(f.entityId);
            if (e == null) continue;
            if (rnd.nextInt(60) == 0) {
                f.tx = cx + (rnd.nextDouble() - 0.5) * 50;
                f.tz = cz + (rnd.nextDouble() - 0.5) * 50;
            }
            double dx = f.tx - f.x, dz = f.tz - f.z, d = Math.sqrt(dx * dx + dz * dz);
            if (d > 0.3) {
                double s = Math.min(d, 0.22);
                f.x += dx / d * s;
                f.z += dz / d * s;
                f.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            }
            e.setPositionAndRotation2(f.x, cy, f.z, f.yaw, 0, 3, false);
            e.setRotationYawHead(f.yaw);
            if (rnd.nextInt(200) == 0 && e instanceof EntityPlayer) ((EntityPlayer) e).swingItem();
        }
        boolean main = b > 0;
        b = Math.abs(b);
        // churn: one leaves, one comes
        if (main && b % 15 == 0) {
            Fake out = null;
            for (int tries = 0; tries < 10 && out == null; tries++) {
                Fake f = lobby.get(rnd.nextInt(lobby.size()));
                if (!f.npc) out = f;
            }
            if (out != null) {
                lobby.remove(out);
                mc.getNetHandler().handleDestroyEntities(new S13PacketDestroyEntities(out.entityId));
                tabRemove(mc, out);
                mc.theWorld.getScoreboard().removePlayerFromTeams(out.name);
            }
            Fake in = newPlayer(false);
            tabAdd(mc, Collections.singletonList(in));
            mc.theWorld.getScoreboard().addPlayerToTeam(in.name, in.team);
            spawn(mc, in);
            lobby.add(in);
            waitingStats.add(in);
            if (in.team.equals("r0mvppp")) chat("§6[MVP§0++§6] " + in.name + " §6joined the lobby!");
        }
        // chat
        if (main && b % 10 == 5) {
            Fake f = lobby.get(rnd.nextInt(lobby.size()));
            if (!f.npc) chat(chatLine(f));
        }
        // stats arriving (the lookups of the tab list come back a few at a time)
        if (b % 2 == 0) {
            for (int k = 0; k < 3 && !waitingStats.isEmpty(); k++) {
                Fake f = waitingStats.remove(waitingStats.size() - 1);
                Map<String, Long> c = new HashMap<String, Long>();
                c.put("bw.star", (long) rnd.nextInt(900));
                c.put("bw.fk", (long) rnd.nextInt(20000));
                c.put("bw.fd", 1L + rnd.nextInt(5000));
                c.put("bw.w", (long) rnd.nextInt(3000));
                c.put("bw.l", 1L + rnd.nextInt(2000));
                c.put("bw.bb", (long) rnd.nextInt(5000));
                c.put("bw.bl", 1L + rnd.nextInt(2000));
                c.put("bw.ws", (long) rnd.nextInt(30));
                StatsApi.devPut(PlayerData.dev(f.id, f.name, f.id.version() == 1, c));
                if (rnd.nextInt(30) == 0) Tags.devFixed.put(f.id, new ArrayList<Tags.Tag>(Collections.singletonList(Tags.devTag("Dev", "§8[§6SN§8]", "§6Sniper§r §7(test)"))));
            }
        }
        if (b % 100 == 50) tabLatency(mc);
        if (main && b % 20 == 0 && side != null) {   // the sidebar's token line changes (Hypixel resends lines)
            Scoreboard sb = mc.theWorld.getScoreboard();
            sb.removeObjectiveFromEntity(lastTokens, side);
            lastTokens = "Tokens: §2" + (8000 + rnd.nextInt(999));
            sb.getValueFromObjective(lastTokens, side).setScorePoints(7);
        }
    }

    private static final String[] TALK = {"anyone 1v1", "bw 4s 2/4", "lf 3s /p join", "1/2 duels", "gg", "who wants to party",
            "selling nothing lol", "4s 3/4 need 1", "hi", "doubles 1/2 anyone", "lfp 4s fkdr 3+", "how do i get to the shop"};

    private static String chatLine(Fake f) {
        int star = rnd.nextInt(900);
        String prefix = "r5none".equals(f.team) || "r6none".equals(f.team) || "r7none".equals(f.team) ? "§7" : rankOf(f.team);
        return "§7[" + star + "✫] " + prefix + f.name + "§f: " + TALK[rnd.nextInt(TALK.length)];
    }

    private static String rankOf(String team) {
        for (String[] r : RANKS) if (r[0].equals(team)) return r[1];
        return "§7";
    }

    /** The way a chat packet comes in (S02 through the net handler: Forge's chat event, FzClient's chat box). */
    private static void chat(String s) {
        Minecraft.getMinecraft().getNetHandler().handleChat(new net.minecraft.network.play.server.S02PacketChat(new ChatComponentText(s), (byte) 0));
    }

    // ---------------------------------------------------------------- the end

    private static void report() {
        for (Map.Entry<String, List<float[]>> e : results.entrySet()) {
            for (float[] r : e.getValue()) {
                LOG.info(String.format(Locale.ROOT, "lobbyhitch SUMMARY %-6s avg=%.2f worst=%.1f >50ms=%d frames=%d", e.getKey(), r[0], r[1], (int) r[2], (int) r[3]));
            }
        }
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, AtomicInteger> e : refused.entrySet()) b.append(e.getKey()).append(" x").append(e.getValue().get()).append(", ");
        LOG.info("lobbyhitch network: skins served locally " + skinsServed.get() + ", OptiFine capes " + capesServed.get() + ", refused (host only): " + (b.length() == 0 ? "none" : b.toString()));
        LOG.info("lobbyhitch recruit picks (not sent): " + recruitSent.get() + ", hitch groups logged " + HitchWatch.logged + " (+" + HitchWatch.suppressed + " held back)");
        if (sampler != null) sampler.report();
    }

    private static void finish(Minecraft mc) {
        done = true;
        try {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), false);
            for (Map.Entry<Setting, JsonElement> e : saved.entrySet()) if (!e.getValue().isJsonNull()) e.getKey().load(e.getValue());
            for (Map.Entry<Module, Boolean> e : savedOn.entrySet()) e.getKey().enabled = e.getValue();
            Tags.devFixed = null;
            StatsApi.devOffline = false;
            dev.fzkc.fzhud.chat.RecruitPickup.devSend = null;
            dev.fzkc.fzhud.stats.PartyCallout.devSend = null;
            mc.gameSettings.limitFramerate = limitBefore;
            mc.gameSettings.enableVsync = vsyncBefore;
            mc.setServerData(serverBefore);
        } catch (Throwable t) {
            LOG.error("lobbyhitch restore", t);
        }
        LOG.info("lobbyhitch done");
        mc.shutdown();
    }

    // ================================================================ sampler (-Dfzclient.lhvar=sample)

    private static Sampler sampler;

    /** Every 1 ms: where the client thread is. Per window group (join / crowd), FzClient methods by inclusive share. */
    private static final class Sampler extends Thread {
        private final Thread target;
        volatile int window = -1;
        private final Map<String, Map<String, int[]>> incl = new HashMap<String, Map<String, int[]>>();
        private final Map<String, Map<String, int[]>> deepest = new HashMap<String, Map<String, int[]>>();
        private final Map<String, int[]> total = new HashMap<String, int[]>(), anyFz = new HashMap<String, int[]>();

        Sampler(Thread target) {
            super("FzClient-LobbySampler");
            this.target = target;
            setDaemon(true);
        }

        private static String group(int w) {
            return w == 1 || w == 4 ? "join" : w == 2 || w == 5 ? "crowd" : w == 3 ? "tab" : w == 6 ? "wait" : "empty";
        }

        @Override
        public void run() {
            while (true) {
                try { Thread.sleep(1); } catch (InterruptedException e) { return; }
                int w = window;
                if (w < 0) continue;
                StackTraceElement[] st = target.getStackTrace();
                if (st.length == 0) continue;
                String g = group(w);
                synchronized (this) {
                    inc(total, g);
                    Map<String, int[]> in = incl.computeIfAbsent(g, k -> new HashMap<String, int[]>());
                    java.util.Set<String> seen = new java.util.HashSet<String>();
                    String deep = null;
                    for (StackTraceElement e : st) {
                        String c = e.getClassName(), m = e.getMethodName();
                        if (c.contains("LobbyHitchTest") || c.endsWith(".DevTest") || c.contains("HitchWatch")) { deep = null; break; }
                        boolean fz = c.startsWith("dev.fzkc.") || m.contains("$fzhud$") || m.startsWith("handler$") || m.startsWith("redirect$")
                                || m.startsWith("modify") && m.contains("$") || m.startsWith("wrap") && m.contains("$");
                        if (!fz) continue;
                        String k = c.substring(c.lastIndexOf('.') + 1) + "." + m;
                        if (deep == null) deep = k + ":" + e.getLineNumber();
                        if (seen.add(k)) inc(in, k);
                    }
                    if (deep != null) {
                        inc(anyFz, g);
                        inc(deepest.computeIfAbsent(g, k -> new HashMap<String, int[]>()), deep);
                    }
                }
            }
        }

        private static void inc(Map<String, int[]> m, String k) {
            int[] v = m.get(k);
            if (v == null) m.put(k, v = new int[1]);
            v[0]++;
        }

        synchronized void report() {
            for (String g : new String[]{"join", "crowd", "tab", "wait"}) {
                int t = total.containsKey(g) ? total.get(g)[0] : 0;
                if (t == 0) continue;
                int fz = anyFz.containsKey(g) ? anyFz.get(g)[0] : 0;
                LOG.info(String.format(Locale.ROOT, "lobbyhitch SAMPLES %s: %d samples, FzClient code on the stack in %.1f%%", g, t, fz * 100.0 / t));
                top(g, "incl", incl.get(g), t, 30);
                top(g, "deepest", deepest.get(g), t, 25);
            }
        }

        private static void top(String g, String what, Map<String, int[]> m, int t, int n) {
            if (m == null) return;
            List<Map.Entry<String, int[]>> l = new ArrayList<Map.Entry<String, int[]>>(m.entrySet());
            l.sort((a, b) -> b.getValue()[0] - a.getValue()[0]);
            for (int i = 0; i < Math.min(n, l.size()); i++) {
                LOG.info(String.format(Locale.ROOT, "lobbyhitch SAMPLES %s %s %5.2f%% %s", g, what, l.get(i).getValue()[0] * 100.0 / t, l.get(i).getKey()));
            }
        }
    }



}
