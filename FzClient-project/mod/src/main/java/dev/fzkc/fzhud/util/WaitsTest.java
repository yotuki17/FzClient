package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Config;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.game.BilliardAI;
import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.chat.KnownNames;
import dev.fzkc.fzhud.cosmetic.Equip;
import dev.fzkc.fzhud.cosmetic.PetFx;
import dev.fzkc.fzhud.cosmetic.SkinLayers3D;
import dev.fzkc.fzhud.feature.AsyncScreenshot;
import dev.fzkc.fzhud.feature.HeightLimit;
import dev.fzkc.fzhud.gui.CosmeticsScreen;
import dev.fzkc.fzhud.integration.MediaSession;
import dev.fzkc.fzhud.integration.SpotifyTimeline;
import dev.fzkc.fzhud.stats.Denick;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.History;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.ImageBufferDownload;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.ThreadDownloadImageData;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=waits): what used to hold up the game's thread (files, the skins of the 3D layer, pets,
 * the music helpers, the screenshot preview, the billiards computer) now happens in the background or costs little, and
 * comes to the same result.
 */
public final class WaitsTest {
    private WaitsTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("waits " + (ok ? "PASS " : "FAIL ") + what);
    }

    private interface Job { void run() throws Exception; }

    /** ms the calling thread needed. */
    private static double ms(Job r) throws Exception {
        long t = System.nanoTime();
        r.run();
        return (System.nanoTime() - t) / 1e6;
    }

    private static Field field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Class<?> c, String name) throws Exception { return (T) field(c, name).get(null); }

    private static void set(Class<?> c, String name, Object v) throws Exception { field(c, name).set(null, v); }

    private static Object call(Class<?> c, String name, Object... args) throws Exception {
        for (Method m : c.getDeclaredMethods()) {
            if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
            m.setAccessible(true);
            return m.invoke(null, args);
        }
        throw new NoSuchMethodException(c.getName() + "." + name);
    }

    private static JsonObject read(File f) throws Exception {
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(r).getAsJsonObject();
        }
    }

    private static File config(Minecraft mc, String name) { return new File(new File(mc.mcDataDir, "config"), name); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    public static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("waits", t);
            check("no error at tick " + w + ": " + t, false);
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        switch (w) {
            case 60: jobs(); break;
            case 64: settings(mc); break;
            case 68: names(mc); break;
            case 72: heights(mc); break;
            case 76: nickSkins(mc, false); break;
            case 96: nickSkins(mc, true); break;
            case 98: lists(mc); break;
            case 100: history(); break;
            case 120: musicStart(); break;
            case 124: billiards(); break;
            case 130: skinsMake(mc); break;
            case 230: musicEnd(); break;
            case 235: preview(mc); break;
            case 246:
                for (int i = 0; i < 2; i++) dropped[i] = call(copies(), "of", false, 64, 64);
                for (int i = 0; i < 2; i++) droppedBuffer[i] = field(copies(), "buffer").getInt(dropped[i]);
                giveUp(dropped[0]);   // before it has come
                break;
            case 250: giveUp(dropped[1]); break;   // it has come meanwhile
            case 254: dropped(); break;
            case 260: {
                double again = ms(() -> AsyncScreenshot.save(mc.mcDataDir, mc.displayWidth, mc.displayHeight, mc.getFramebuffer()));
                LOG.info(String.format("waits screenshot: the second one %.1f ms", again));
                DevTest.shot(mc, "waits_preview");
                break;
            }
            case 265:
                shotSame();
                pets();
                break;
            case 268:
                set(CosmeticsScreen.class, "tab", 3);
                mc.displayGuiScreen(new CosmeticsScreen(null));
                break;
            case 330: DevTest.shot(mc, "waits_pets"); break;
            case 352:
                LOG.info("waits done fails=" + fails);
                mc.shutdown();
                break;
            default:
        }
        if (w >= 140 && w < 225) skins(mc);
        if (w == 226) skinComing(mc);
        if (w >= 337 && w <= 350) skinCame(mc, w);
    }

    // ------------------------------------------------------------------ files

    private static void jobs() {
        final List<Integer> got = Collections.synchronizedList(new ArrayList<Integer>());
        for (int i = 0; i < 50; i++) {
            final int n = i;
            FileJobs.run(() -> got.add(n));
        }
        boolean ok = FileJobs.finish(5000) && got.size() == 50;
        for (int i = 0; ok && i < 50; i++) ok = got.get(i) == i;
        check("50 file jobs, one after another in their order", ok);
        final List<String> written = Collections.synchronizedList(new ArrayList<String>());
        FileJobs.Newest<String> file = new FileJobs.Newest<String>(written::add);
        FileJobs.run(() -> sleep(100));
        for (int i = 1; i <= 5; i++) file.write("v" + i);
        FileJobs.finish(5000);
        file.write("v6");
        FileJobs.finish(5000);
        check("of five versions waiting only the newest is written, a later one too: " + written, written.equals(Arrays.asList("v5", "v6")));
        FileJobs.run(() -> { throw new IllegalStateException("made up"); });
        final boolean[] after = {false};
        FileJobs.run(() -> after[0] = true);
        FileJobs.finish(5000);
        check("a job that fails does not stop the next one", after[0]);
    }

    private static boolean saved(File f) throws Exception {
        return read(f).getAsJsonObject("modules").getAsJsonObject(Modules.recruit.id).getAsJsonObject("settings")
                .get(Modules.recruitOn.key).getAsBoolean();
    }

    private static void settings(Minecraft mc) throws Exception {
        File f = config(mc, "fzclient.json");
        Config.save();
        FileJobs.finish(5000);
        boolean was = Modules.recruitOn.value;
        Modules.recruitOn.value = !was;
        double t = ms(Config::save);
        boolean done = FileJobs.finish(5000);
        check(String.format("settings: a changed switch is in the file, the game waited %.1f ms", t), done && saved(f) == !was);
        f.setLastModified(1_600_000_000_000L);
        Config.save();
        FileJobs.finish(5000);
        check("settings: nothing changed, nothing written", f.lastModified() == 1_600_000_000_000L);
        FileJobs.run(() -> sleep(100));
        Modules.recruitOn.value = was;
        Config.save();
        Modules.recruitOn.value = !was;
        Config.save();
        Modules.recruitOn.value = was;
        Config.save();
        FileJobs.finish(5000);
        check("settings: three saves at once, the file has the last one", saved(f) == was);
        // the file cannot be replaced: the next save writes although nothing changed since
        Modules.recruitOn.value = !was;
        call(Config.class, "write", (Object) null);   // (no text: fails before the file is touched)
        Config.save();
        FileJobs.finish(5000);
        check("settings: written again after a save that failed", saved(f) == !was);
        Modules.recruitOn.value = was;
        Config.save();
        FileJobs.finish(5000);
        check("settings: back as they were", saved(f) == was);
    }

    private static boolean has(JsonObject names, String account, String name) {
        JsonObject a = names.getAsJsonObject("accounts").getAsJsonObject(account);
        if (a == null) return false;
        for (JsonElement e : a.getAsJsonArray("friends")) if (e.getAsString().equals(name)) return true;
        return false;
    }

    private static void names(Minecraft mc) throws Exception {
        Class<?> k = KnownNames.class;
        File f = config(mc, "fzclient-names.json");
        Map<String, String> friends = get(k, "friends");
        check("names: read while the game starts", KnownNamesLoaded());
        friends.clear();
        friends.put("waitsfriend", "WaitsFriend");
        call(k, "changed");
        double t = ms(() -> call(k, "save"));
        FileJobs.finish(5000);
        String me = get(k, "loadedFor");
        check(String.format("names: in the file, the game waited %.2f ms", t), has(read(f), me, "WaitsFriend"));
        // the same names, but as those of another account: they must be written before this account's own come back
        friends.put("other", "OtherFriend");
        set(k, "loadedFor", "00waits00");
        call(k, "changed");
        FileJobs.run(() -> sleep(100));
        call(k, "checkAccount");
        call(k, "checkAccount");
        boolean kept = friends.size() == 2;
        FileJobs.finish(5000);
        call(k, "checkAccount");
        JsonObject o = read(f);
        check("names: another account, the old one's names stay until they are written", kept && has(o, "00waits00", "OtherFriend"));
        check("names: then this account's own names are there " + friends.values(), me.equals(get(k, "loadedFor")) && friends.size() == 1 && friends.containsKey("waitsfriend")
                && has(o, me, "WaitsFriend") && !has(o, me, "OtherFriend"));
    }

    private static boolean KnownNamesLoaded() throws Exception { return KnownNamesField("loaded"); }

    private static boolean KnownNamesField(String n) throws Exception { return field(KnownNames.class, n).getBoolean(null); }

    private static void heights(Minecraft mc) throws Exception {
        Class<?> h = HeightLimit.class;
        File f = config(mc, "fzclient-heightlimits.json");
        Files.write(f.toPath(), "{\"BEDWARS:Lighthouse\":100,\"BEDWARS:Waits\":90}".getBytes(StandardCharsets.UTF_8));
        Map<String, Integer> limits = get(h, "limits");
        limits.clear();
        set(h, "loaded", false);
        FileJobs.run(() -> sleep(50));
        double t = ms(() -> call(h, "load"));
        limits.put("BEDWARS:Waits", 88);   // learned while the file is being read
        FileJobs.run(() -> {
            try { call(h, "save"); } catch (Exception e) { throw new RuntimeException(e); }
        });
        FileJobs.finish(5000);
        JsonObject o = read(f);
        check(String.format("height limits: the file's and the one learned meanwhile %s, the game waited %.2f ms", o, t),
                limits.get("BEDWARS:Lighthouse") == 100 && o.get("BEDWARS:Lighthouse").getAsInt() == 100 && o.get("BEDWARS:Waits").getAsInt() == 88);
    }

    private static void nickSkins(Minecraft mc, boolean later) throws Exception {
        Class<?> d = Denick.class;
        File f = config(mc, "fzclient-nickskins.json");
        Map<String, Set<String>> skins = get(d, "SKIN_NICKS");
        if (!later) {
            Files.write(f.toPath(), "{\"abc\":[\"*\",\"nickone\"],\"def\":[\"nicktwo\"]}".getBytes(StandardCharsets.UTF_8));
            skins.clear();
            set(d, "skinsState", 0);
            double t = ms(() -> call(d, "skinsHere"));
            check(String.format("nick skins: not there at once, the game waited %.2f ms", t), Boolean.FALSE.equals(call(d, "skinsHere")));
            return;
        }
        check("nick skins: there a moment later " + skins, Boolean.TRUE.equals(call(d, "skinsHere")) && skins.size() == 2
                && skins.get("abc").equals(new HashSet<String>(Arrays.asList("*", "nickone"))));
        skins.get("def").add("nickthree");
        double t = ms(() -> call(d, "saveSkins"));
        FileJobs.finish(5000);
        JsonObject o = read(f);
        check(String.format("nick skins: written %s, the game waited %.2f ms", o, t), o.getAsJsonArray("def").size() == 2 && o.getAsJsonArray("abc").size() == 2);
    }

    /** Another program (a virus scanner) has the new file open just when it is to take the old one's place. */
    private static void held(Minecraft mc) throws Exception {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return;   // (elsewhere this does not get in the way)
        File f = config(mc, "fzclient-waits-test.json"), tmp = new File(f.getPath() + ".tmp");
        Files.write(f.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        Files.write(tmp.toPath(), "new".getBytes(StandardCharsets.UTF_8));
        boolean refused = false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(tmp)) {
            FileJobs.replace(tmp, f);
        } catch (java.io.IOException e) {
            refused = true;
        }
        String kept = f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "no file";
        FileJobs.replace(tmp, f);
        String then = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        check("a saved file is not lost while another program holds the new one: " + kept + ", afterwards " + then, refused && kept.equals("old") && then.equals("new"));
        f.delete();
    }

    private static void lists(Minecraft mc) throws Exception {
        held(mc);
        Class<?>[] both = {Class.forName("dev.fzkc.fzhud.feature.Watchlist"), Class.forName("dev.fzkc.fzhud.stats.TagIgnore")};
        String[] files = {"fzclient-watchlist.json", "fzclient-tagignore.json"};
        for (int i = 0; i < 2; i++) {
            final Class<?> c = both[i];
            File f = config(mc, files[i]);
            byte[] was = f.isFile() ? Files.readAllBytes(f.toPath()) : null;
            boolean ahead = field(c, "loaded").getBoolean(null);
            Files.write(f.toPath(), "[{\"name\":\"WaitsOne\"},{\"name\":\"WaitsTwo\",\"uuid\":\"00000000-0000-4000-8000-000000000001\"}]".getBytes(StandardCharsets.UTF_8));
            Map<String, ?> list = get(c, "LIST");
            Map<String, Object> old = new java.util.LinkedHashMap<String, Object>(list);
            list.clear();
            set(c, "loaded", false);
            call(c, "readAhead");
            FileJobs.finish(5000);
            boolean read = list.size() == 2 && list.containsKey("waitsone");
            list.remove("waitsone");
            double t = ms(() -> call(c, "save"));
            FileJobs.finish(5000);
            String now = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            check(String.format("%s: read at the start %s, read and written in the background, the game waited %.2f ms", files[i], ahead, t),
                    ahead && read && now.contains("WaitsTwo") && !now.contains("WaitsOne"));
            list.clear();
            @SuppressWarnings("unchecked") Map<String, Object> back = (Map<String, Object>) list;
            back.putAll(old);
            if (was == null) f.delete(); else Files.write(f.toPath(), was);
        }
    }

    // ------------------------------------------------------------------ stats history

    private static void history() throws Exception {
        final int players = 1500, snaps = 6;
        Random r = new Random(4);
        List<Map<String, Long>> sets = new ArrayList<Map<String, Long>>();
        String[] games = {"bw", "sw", "duels", "bb"}, keys = {"w", "l", "k", "d", "fk", "fd", "bb", "bl", "ws", "star"};
        for (int s = 0; s < snaps; s++) {
            Map<String, Long> c = new HashMap<String, Long>();
            for (String g : games) for (String k : keys) c.put(g + "." + k, 1000L + r.nextInt(100000));
            sets.add(c);
        }
        final long day = 24 * 3600_000L;
        for (int i = 0; i < players; i++) {
            UUID id = new UUID(0xF2C11E47L, i);
            for (int s = 0; s < snaps; s++) {
                long ago = (snaps - s) * 3 * day;
                if (s == 0) History.devPut(id, ago, sets.get(s)); else History.devAdd(id, ago, sets.get(s));
            }
        }
        set(History.class, "dirty", true);
        final double[] took = {0};
        Thread t = new Thread(() -> {
            long t0 = System.nanoTime();
            Stats.saveHistory();
            took[0] = (System.nanoTime() - t0) / 1e6;
        });
        t.start();
        double longest = 0;
        int asked = 0;
        final Map<String, Long> now = new HashMap<String, Long>();
        for (String k : keys) now.put(k, sets.get(0).get("bw." + k));
        final PlayerData d = PlayerData.dev(new UUID(0xF2C11E47L, 77), "Waits", false, sets.get(1));
        boolean found = true;
        while (t.isAlive()) {
            final Object[] base = new Object[1];
            longest = Math.max(longest, ms(() -> {
                base[0] = call(History.class, "base", new UUID(0xF2C11E47L, 5), History.Period.WEEKLY, Game.BEDWARS, now);
                call(History.class, "record", d);
            }));
            found &= base[0] != null;
            asked++;
            sleep(1);
        }
        check(String.format("history: %d looks at it while the file is written (%.0f ms): %.1f ms at most", asked, took[0], longest),
                found && asked > 3 && longest < Math.max(12, took[0] / 4));
        JsonObject file = read(config(Minecraft.getMinecraft(), "fzclient-stats-history.json")).getAsJsonObject("players");
        JsonObject one = file.getAsJsonObject(new UUID(0xF2C11E47L, 9).toString().replace("-", ""));
        boolean same = one.getAsJsonArray("s").size() == snaps;
        for (int s = 0; same && s < snaps; s++) {
            for (Map.Entry<String, Long> e : sets.get(s).entrySet()) {
                same &= one.getAsJsonArray("s").get(s).getAsJsonArray().get(1).getAsJsonObject().get(e.getKey()).getAsLong() == e.getValue();
            }
        }
        check("history: all " + file.entrySet().size() + " players are in the file, with their numbers", file.entrySet().size() >= players && same);
        for (int i = 0; i < players; i++) History.devPut(new UUID(0xF2C11E47L, i), 0, null);
        set(History.class, "dirty", true);
        Stats.saveHistory();
        // a player taken over from the quiet lobby look-ups
        Modules.statsHistory.value = true;
        double w = ms(() -> call(History.class, "recordLater", d));
        ((java.util.concurrent.ExecutorService) get(History.class, "IO")).submit(() -> { }).get();
        check(String.format("history: recorded in the background, the game waited %.2f ms", w),
                call(History.class, "base", d.id, History.Period.WEEKLY, Game.BEDWARS, now) != null);
        History.devPut(d.id, 0, null);
    }

    // ------------------------------------------------------------------ music helpers

    /** Answers every line it gets (a key) with that letter as the song's title: no player of this PC is touched. */
    private static final String ECHO = "while($true){$l=[Console]::In.ReadLine();if($l -eq $null){exit};"
            + "$b=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($l));"
            + "[Console]::Out.WriteLine(\"S 4 0 1000 0 QQ== $b QQ==\");[Console]::Out.Flush()}";
    private static double keyMs, spotifyMs;

    private static void musicStart() throws Exception {
        if (!System.getProperty("os.name", "").toLowerCase().startsWith("windows")) return;
        set(MediaSession.class, "script", ECHO);
        keyMs = ms(() -> MediaSession.command(MediaSession.ANY, 'P'));
        spotifyMs = ms(SpotifyTimeline::keepAlive);
        long until = System.currentTimeMillis() + 15000;
        while (!"P".equals(MediaSession.title) && System.currentTimeMillis() < until) sleep(20);
        check(String.format("music: a key pressed before the helper runs gets there (title \"%s\"), the game waited %.2f ms", MediaSession.title, keyMs),
                "P".equals(MediaSession.title));
        double t = ms(() -> MediaSession.command(MediaSession.ANY, 'N'));
        until = System.currentTimeMillis() + 5000;
        while (!"N".equals(MediaSession.title) && System.currentTimeMillis() < until) sleep(20);
        check(String.format("music: the next key too (title \"%s\"), %.2f ms", MediaSession.title, t), "N".equals(MediaSession.title));
        // another app is picked while a helper is being started, then a key pressed: it is for that app's helper
        set(MediaSession.class, "script", ECHO.replace("GetBytes($l)", "GetBytes($l+'%FILTER%')"));
        ((Process) get(MediaSession.class, "helper")).destroy();
        set(MediaSession.class, "helper", null);
        set(MediaSession.class, "nextCheck", 0L);
        MediaSession.keepAlive(1);
        MediaSession.command(2, 'P');
        until = System.currentTimeMillis() + 15000;
        while (!"P2".equals(MediaSession.title) && System.currentTimeMillis() < until) sleep(20);
        check("music: a key pressed right after another app was picked goes to that one (title \"" + MediaSession.title + "\")", "P2".equals(MediaSession.title));
    }

    private static void musicEnd() throws Exception {
        if (!System.getProperty("os.name", "").toLowerCase().startsWith("windows")) return;
        Process a = get(MediaSession.class, "helper"), b = get(SpotifyTimeline.class, "helper");
        check(String.format("music: Spotify's helper was started, the game waited %.2f ms", spotifyMs), b != null && !field(SpotifyTimeline.class, "failed").getBoolean(null));
        if (a != null) a.destroy();
        if (b != null) b.destroy();
    }

    // ------------------------------------------------------------------ billiards

    private static void billiards() throws Exception {
        List<String> names = Arrays.asList("Host", BilliardAI.CPU_NAME);
        boolean same = true;
        double longest = 0;
        BilliardGame g = new BilliardGame(names);
        g.setCurrentPlayer(BilliardAI.CPU_NAME);
        for (int i = 0; i < 12 && g.getState() != BilliardGame.State.GAME_OVER; i++) {
            g.setCurrentPlayer(BilliardAI.CPU_NAME);
            final BilliardGame here = g, copy = g.copy();
            if (g.getState() == BilliardGame.State.BALL_IN_HAND) {
                BilliardAI.Place[] p = new BilliardAI.Place[2];
                longest = Math.max(longest, ms(() -> p[0] = new BilliardAI(i(7), 1.5).choosePlace(here)));
                p[1] = new BilliardAI(i(7), 1.5).choosePlace(copy);
                same &= p[0].x == p[1].x && p[0].z == p[1].z;
                g.placeCueBall(BilliardAI.CPU_NAME, p[0].x, p[0].z);
            } else {
                BilliardAI.Shot[] s = new BilliardAI.Shot[2];
                longest = Math.max(longest, ms(() -> s[0] = new BilliardAI(i(7), 1.5).chooseShot(here)));
                s[1] = new BilliardAI(i(7), 1.5).chooseShot(copy);
                same &= s[0].dirX == s[1].dirX && s[0].dirZ == s[1].dirZ && s[0].power == s[1].power;
                g.shoot(BilliardAI.CPU_NAME, s[0].dirX, s[0].dirZ, s[0].power, 0.0);
                g.fastForward();
            }
        }
        check(String.format("billiards: the computer decides the same on a copy of the table (it thinks up to %.0f ms)", longest), same);
    }

    private static long i(long seed) { return seed; }

    // ------------------------------------------------------------------ 3D skins

    private static final List<ResourceLocation> SKINS = new ArrayList<ResourceLocation>();
    private static double keptMs, backMs, buildMs;
    private static int compared, built;
    private static boolean skinsSame = true;

    private static void skinsMake(Minecraft mc) throws Exception {
        File dir = new File(mc.mcDataDir, "waits-skins");
        dir.mkdirs();
        Random r = new Random(9);
        int[][] sizes = {{64, 64}, {64, 32}, {128, 128}};
        for (int n = 0; n < 40; n++) {
            int[] s = sizes[n % 8 == 6 ? 1 : n % 8 == 7 ? 2 : 0];
            BufferedImage img = new BufferedImage(s[0], s[1], BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < s[1]; y++) for (int x = 0; x < s[0]; x++) {
                int a = r.nextInt(3) == 0 ? 0 : r.nextInt(6) == 0 ? r.nextInt(256) : 255;
                img.setRGB(x, y, a << 24 | r.nextInt(0x1000000));
            }
            File f = new File(dir, n + ".png");
            ImageIO.write(img, "png", f);
            ResourceLocation at = new ResourceLocation("skins/waits" + n);
            mc.getTextureManager().loadTexture(at, new ThreadDownloadImageData(f, "http://127.0.0.1:9/none", new ResourceLocation("textures/entity/steve.png"), new ImageBufferDownload()));
            SKINS.add(at);
        }
        SKINS.add(new ResourceLocation("textures/entity/steve.png"));   // (not a downloaded one: read back as before)
    }

    private static int skinAt, pixelsAt = -1;

    private static void skins(Minecraft mc) throws Exception {
        int t = skinAt;
        if (t >= SKINS.size()) {
            if (t == SKINS.size()) {
                skinAt++;
                check(String.format("3D skins: %d skins the same from memory (%.2f ms each) and read back (%.2f ms each)", compared, keptMs / compared, backMs / compared), skinsSame && compared == SKINS.size() - 1);
                check(String.format("3D skins: %d built, %.2f ms each", built, buildMs / Math.max(1, built)), built == SKINS.size());
            }
            return;
        }
        ResourceLocation at = SKINS.get(t);
        Object[] two = pixelsAt == t ? null : SkinLayers3D.devPixels(at);
        pixelsAt = t;
        if (two == null) {
            // (compared already, not built yet)
        } else if (two[0] != null) {
            compared++;
            keptMs += (Long) two[2] / 1e6;
            backMs += (Long) two[3] / 1e6;
            if (!Arrays.equals((int[]) two[0], (int[]) two[1])) {
                skinsSame = false;
                LOG.info("waits differs: " + at);
            }
        } else if (t != SKINS.size() - 1) {
            skinsSame = false;
            LOG.info("waits not kept: " + at);
        }
        int n = SkinLayers3D.devBuilds;
        long ns = SkinLayers3D.devBuildNs;
        Object mesh = call(SkinLayers3D.class, "mesh", at, false);
        if (mesh == null) return;
        built++;
        buildMs += (SkinLayers3D.devBuildNs - ns) / 1e6;
        skinAt++;
    }

    private static final ResourceLocation COMING = new ResourceLocation("skins/waitscoming");
    private static ThreadDownloadImageData coming;
    private static Object cameMesh;

    /** A skin whose picture is not there yet (the game shows the default one under its name): nothing may be built from that. */
    private static void skinComing(Minecraft mc) throws Exception {
        coming = new ThreadDownloadImageData(new File(mc.mcDataDir, "waits-skins/none.png"), "http://127.0.0.1:9/none", new ResourceLocation("textures/entity/steve.png"), new ImageBufferDownload());
        mc.getTextureManager().loadTexture(COMING, coming);
        check("3D skins: a skin that is still being downloaded stays flat", call(SkinLayers3D.class, "mesh", COMING, false) == null);
    }

    private static void skinCame(Minecraft mc, int w) throws Exception {
        if (w == 337) coming.setBufferedImage(ImageIO.read(new File(mc.mcDataDir, "waits-skins/0.png")));
        Object m = call(SkinLayers3D.class, "mesh", COMING, false);
        if (w == 343) {
            check("3D skins: it is built once it is there", m != null);
            cameMesh = m;
            Stamp.resources++;
        }
        if (w == 350) check("3D skins: built again after a change of the resource packs", m != null && m != cameMesh);
    }

    // ------------------------------------------------------------------ screenshot, pets

    private static void preview(Minecraft mc) throws Exception {
        Modules.screenshot.enabled = true;
        Modules.screenshotAsync.value = true;
        Modules.screenshotPreview.value = true;
        Modules.screenshotCopy.value = false;   // (the clipboard is the user's)
        final IChatComponent[] said = new IChatComponent[1];
        double t = ms(() -> said[0] = AsyncScreenshot.save(mc.mcDataDir, mc.displayWidth, mc.displayHeight, mc.getFramebuffer()));
        LOG.info(String.format("waits screenshot %dx%d: the game waited %.1f ms", mc.displayWidth, mc.displayHeight, t));
        Object name = ((ChatComponentTranslation) said[0]).getFormatArgs()[0];
        shotFile = new File(((IChatComponent) name).getChatStyle().getChatClickEvent().getValue());
        // the same picture the old way
        Framebuffer fb = mc.getFramebuffer();
        final boolean useFb = OpenGlHelper.isFramebufferEnabled();
        final int tw = useFb ? fb.framebufferTextureWidth : mc.displayWidth, th = useFb ? fb.framebufferTextureHeight : mc.displayHeight;
        if (useFb) GlStateManager.bindTexture(fb.framebufferTexture);
        final IntBuffer[] read = new IntBuffer[1];
        t = ms(() -> {
            read[0] = BufferUtils.createIntBuffer(tw * th);
            if (useFb) GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, read[0]);
            else GL11.glReadPixels(0, 0, tw, th, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, read[0]);
        });
        IntBuffer buf = read[0];
        LOG.info(String.format("waits screenshot: reading it back at once takes %.1f ms (framebuffer %s)", t, useFb));
        shotPixels = new int[mc.displayWidth * mc.displayHeight];
        for (int y = 0; y < mc.displayHeight; y++) for (int x = 0; x < mc.displayWidth; x++) {
            shotPixels[y * mc.displayWidth + x] = buf.get((mc.displayHeight - 1 - y) * tw + x) | 0xFF000000;
        }
        double s = ms(() -> call(AsyncScreenshot.PreviewHud.class, "show", new int[768 * 432], 192, 108, 768, 432));
        LOG.info(String.format("waits preview handed over in %.1f ms", s));
    }

    private static final Object[] dropped = new Object[2];
    private static final int[] droppedBuffer = new int[2];
    private static boolean came;

    private static Class<?> copies() throws Exception { return Class.forName("dev.fzkc.fzhud.feature.AsyncScreenshot$Copy"); }

    /** The thread that writes the picture gives up. */
    private static void giveUp(final Object copy) throws Exception {
        came = field(copies(), "mapped").getBoolean(copy);
        final Method get = copies().getDeclaredMethod("get");
        get.setAccessible(true);
        Thread t = new Thread(() -> {
            Thread.currentThread().interrupt();
            try { get.invoke(copy); } catch (Exception expected) { }
        });
        t.start();
        t.join(5000);
    }

    private static void dropped() throws Exception {
        if (droppedBuffer[0] == 0) return;   // no OpenGL 3.2: there is no buffer
        List<?> coming = get(copies(), "COMING");
        boolean gone = true;
        for (int i = 0; i < 2; i++) {
            gone &= !GL15.glIsBuffer(droppedBuffer[i]) && field(copies(), "buffer").getInt(dropped[i]) == 0 && !coming.contains(dropped[i]);
        }
        check("screenshot: when nobody reads it any more its buffer is given back (before it came, and after: " + came + ")", gone && came);
    }

    private static File shotFile;
    private static int[] shotPixels;

    private static void shotSame() throws Exception {
        BufferedImage img = ImageIO.read(shotFile);
        check("screenshot: the file holds every pixel of the screen", Arrays.equals(shotPixels, img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth())));
    }

    private static void pets() throws Exception {
        StringBuilder sb = new StringBuilder();
        double sum = 0;
        boolean all = true;
        for (String p : Equip.PETS) {
            if (p.isEmpty()) continue;
            final Object[] k = new Object[1];
            double t = ms(() -> k[0] = call(PetFx.class, "kind", p));
            all &= k[0] != null && k[0] == call(PetFx.class, "kind", p);
            sum += t;
            sb.append(String.format(" %s %.2f", p, t));
        }
        check(String.format("pets: each is made once, when first drawn: all of them %.1f ms;%s", sum, sb), all);
    }
}
