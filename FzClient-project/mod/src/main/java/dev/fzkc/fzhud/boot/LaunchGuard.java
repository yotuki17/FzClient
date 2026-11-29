package dev.fzkc.fzhud.boot;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * FzClient only runs when the FzClient Launcher started the game. In any other launcher the jar stays in mods/
 * but does nothing: no mixins (see FzMixinPlugin), no features, and a note on the title screen.
 * <p>
 * The launcher proves it started the game in one of two ways:
 * <ul>
 *   <li>a launch ticket: it writes %APPDATA%\FzClient Launcher\launch.ticket ("token time") and passes the same
 *       token as -Dfzclient.ticket; a ticket is only good for a few minutes and is removed once the game read it,
 *       so copying the command line into another launcher does not work later</li>
 *   <li>the link of the running launcher: -Dfzclient.link=port:token and 127.0.0.1:port really answering (launchers
 *       before 1.1.0 only have this; they may start a newer FzClient jar before updating themselves)</li>
 * </ul>
 * No Minecraft classes here: this runs while mixins are being set up, before the game exists.
 */
public final class LaunchGuard {
    private LaunchGuard() {}

    private static final long TICKET_LIFE_MS = 20 * 60 * 1000L;
    private static Boolean ok;

    /**
     * A value the launcher hands over ("token", "ticket", "link"). Launcher 1.4.4+ writes them as one JSON line to
     * the game's standard input (and sets FZCLIENT_STDIN=1), keeping the command line the same every start so
     * Discord knows the game again; older launchers pass -Dfzclient.link / -Dfzclient.ticket.
     */
    public static String launchValue(String name) {
        String v = System.getProperty("fzclient." + name);
        if (v != null && !v.isEmpty()) return v;
        v = handover().get(name);
        return v == null ? "" : v;
    }

    /**
     * Where the line read from stdin is kept for the whole game: this class is loaded twice (once while the mixins
     * are set up, once more by the game's own class loader) and stdin can be read only once, so the copy is kept
     * in launchwrapper's blackboard, which both see.
     */
    private static final String BLACKBOARD_KEY = "fzclient.handover";

    /** Reads the launcher's line from stdin once (only when FZCLIENT_STDIN says it is there; a few seconds at most). */
    @SuppressWarnings("unchecked")
    private static java.util.Map<String, String> handover() {
        java.util.Map<String, Object> board = null;
        try {
            board = net.minecraft.launchwrapper.Launch.blackboard;
        } catch (Throwable ignored) {
            // no launchwrapper (a plain test): read once per class then
        }
        // one lock for both copies of this class (not System.in: the reading thread needs that one)
        synchronized (board != null ? board : (Object) LaunchGuard.class) {
            if (board != null && board.get(BLACKBOARD_KEY) instanceof java.util.Map) {
                return (java.util.Map<String, String>) board.get(BLACKBOARD_KEY);
            }
            if (board == null && handover != null) return handover;
            java.util.Map<String, String> m = readHandover();
            if (board != null) board.put(BLACKBOARD_KEY, m);
            handover = m;
            return m;
        }
    }

    private static java.util.Map<String, String> handover;

    private static java.util.Map<String, String> readHandover() {
        final java.util.Map<String, String> m = new java.util.HashMap<String, String>();
        try {
            if (!"1".equals(System.getenv("FZCLIENT_STDIN"))) return m;
            final String[] line = new String[1];
            // made here, not in the thread: this runs while the mixins are set up, with the game's class loader
            // locked, so the thread must not need to load any class itself (it would wait for the 5 s below)
            final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, StandardCharsets.UTF_8));
            Thread t = new Thread(() -> {
                try {
                    line[0] = in.readLine();
                } catch (Throwable ignored) {
                }
            }, "FzClient-Handover");
            t.setDaemon(true);
            t.start();
            t.join(5000L);
            if (line[0] == null) return m;
            com.google.gson.JsonObject o = new com.google.gson.JsonParser().parse(line[0]).getAsJsonObject();
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> e : o.entrySet()) {
                if (e.getValue().isJsonPrimitive()) m.put(e.getKey(), e.getValue().getAsString());
            }
        } catch (Throwable ignored) {
            // nothing handed over: the guard then says no, the token stays the placeholder
        }
        return m;
    }

    public static synchronized boolean ok() {
        if (ok == null) ok = check();
        return ok;
    }

    /** The launcher's data folder, as Electron's app.getPath('appData') (self-contained: runs before the game). */
    private static File ticketFile() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String home = System.getProperty("user.home", "");
        File appData;
        if (os.startsWith("windows")) {
            String a = System.getenv("APPDATA");
            if (a == null) return null;
            appData = new File(a);
        } else if (os.startsWith("mac")) {
            appData = new File(home, "Library/Application Support");
        } else {
            String xdg = System.getenv("XDG_CONFIG_HOME");
            appData = xdg != null && !xdg.isEmpty() ? new File(xdg) : new File(home, ".config");
        }
        return new File(new File(appData, "FzClient Launcher"), "launch.ticket");
    }

    private static boolean check() {
        try {
            if (devEnvironment()) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (ticketValid()) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (linkAnswers()) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** gradle runClient (the deobfuscated development game). */
    private static boolean devEnvironment() {
        Object v = net.minecraft.launchwrapper.Launch.blackboard == null ? null
                : net.minecraft.launchwrapper.Launch.blackboard.get("fml.deobfuscatedEnvironment");
        return Boolean.TRUE.equals(v);
    }

    private static boolean ticketValid() throws Exception {
        String want = launchValue("ticket");
        if (!want.matches("[0-9a-f]{32,64}")) return false;
        File f = ticketFile();
        if (f == null || !f.isFile()) return false;
        String[] parts = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim().split("\\s+");
        if (parts.length < 2 || !parts[0].equals(want)) return false;
        long age = System.currentTimeMillis() - Long.parseLong(parts[1]);
        return age >= -60000L && age < TICKET_LIFE_MS;
    }

    private static boolean linkAnswers() throws Exception {
        String link = launchValue("link");
        int colon = link.indexOf(':');
        if (colon <= 0 || !link.substring(colon + 1).matches("[0-9a-f]{16,64}")) return false;
        int port = Integer.parseInt(link.substring(0, colon));
        if (port <= 0 || port > 65535) return false;
        // only connect and close: the launcher drops a connection that does not say its token
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 1500);
            return true;
        }
    }

    /** Called once the mod is running: the ticket is used up. */
    public static void consumeTicket() {
        try {
            File f = ticketFile();
            if (f != null && f.isFile()) f.delete();
        } catch (Throwable ignored) {
        }
    }
}
