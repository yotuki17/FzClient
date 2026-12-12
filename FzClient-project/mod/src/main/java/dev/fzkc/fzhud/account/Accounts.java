package dev.fzkc.fzhud.account;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Session;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Accounts you can switch to from the title screen. Microsoft accounts keep only their refresh token (encrypted
 * with Windows' per-user encryption, see Protect) in .minecraft/config/fzclient-accounts.json; the Minecraft
 * token is fetched again on every switch. The account the game was started with (from the launcher) is always
 * listed too, as long as the game runs.
 */
public final class Accounts {
    private Accounts() {}

    public static final class Account {
        public final String type;   // "msa" or "offline"
        public String name;
        public final String uuid;   // without dashes
        String refreshSealed;       // msa only

        Account(String type, String name, String uuid) {
            this.type = type;
            this.name = name;
            this.uuid = uuid.replace("-", "");
        }

        public boolean microsoft() { return "msa".equals(type); }
    }

    private static final List<Account> list = new ArrayList<Account>();
    private static boolean loaded;
    /** The session the launcher started the game with. */
    private static Session launch;

    /** What the launcher puts on the command line instead of the token (launcher: Game.TOKEN_PLACEHOLDER). */
    private static final String TOKEN_PLACEHOLDER = "fzclient-env";

    /**
     * The launcher hands the Minecraft token over through stdin (LaunchGuard) and puts only a placeholder on the
     * command line, so the command line is the same every start (Discord knows the game again) and the token is
     * not on show. Puts the real token into the session: at the end of Minecraft's constructor (MixinMinecraft),
     * before any mod starts, and again in FzHud.init in case the mixins are off.
     */
    public static void restoreLaunchToken(Session s) {
        try {
            if (s == null || !TOKEN_PLACEHOLDER.equals(s.getToken())) return;
            String t = dev.fzkc.fzhud.boot.LaunchGuard.launchValue("token");
            if (t.isEmpty()) return;
            ReflectionHelper.setPrivateValue(Session.class, s, t, "token", "field_148258_c");
        } catch (Throwable ignored) {
            // the game then plays with the placeholder: servers would refuse the login, nothing worse
        }
    }

    /** Remembers the launcher's session (call once at start-up, before anything switches). */
    public static void init() {
        if (launch == null) launch = Minecraft.getMinecraft().getSession();
    }

    public static Session launchSession() {
        init();
        return launch;
    }

    public static synchronized List<Account> saved() {
        load();
        return new ArrayList<Account>(list);
    }

    // ------------------------------------------------------------------ switching

    /** Puts a session into the running game (servers you join from now on see this account). */
    public static void apply(Session s) {
        ReflectionHelper.setPrivateValue(Minecraft.class, Minecraft.getMinecraft(), s, "session", "field_71449_j");
    }

    /** Session for an offline account: the same UUID Minecraft itself gives offline players. */
    public static Session offlineSession(String name) {
        UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        return new Session(name, id.toString().replace("-", ""), "0", "legacy");
    }

    /** Signs a saved account in again (blocks: Microsoft accounts go to the network). */
    public static Session sessionFor(Account a) throws Exception {
        if (!a.microsoft()) return offlineSession(a.name);
        String refresh = Protect.open(a.refreshSealed);
        if (refresh == null) throw new MsAuth.AuthError("もう一度ログインしてください");
        MsAuth.Result r = MsAuth.refresh(refresh);
        synchronized (Accounts.class) {
            a.name = r.name;
            if (r.refreshToken != null) a.refreshSealed = Protect.seal(r.refreshToken);
            save();
        }
        return new Session(r.name, r.uuid, r.accessToken, "mojang");
    }

    // ------------------------------------------------------------------ adding / removing

    /** Saves a finished Microsoft sign-in and returns its session. */
    public static synchronized Session addMicrosoft(MsAuth.Result r) {
        load();
        Account a = find(r.uuid);
        if (a == null || !a.microsoft()) {
            if (a != null) list.remove(a);
            a = new Account("msa", r.name, r.uuid);
            list.add(a);
        }
        a.name = r.name;
        a.refreshSealed = Protect.seal(r.refreshToken);
        save();
        return new Session(r.name, r.uuid, r.accessToken, "mojang");
    }

    public static synchronized Session addOffline(String name) {
        load();
        Session s = offlineSession(name);
        if (find(s.getPlayerID()) == null) {
            list.add(new Account("offline", name, s.getPlayerID()));
            save();
        }
        return s;
    }

    public static synchronized void remove(Account a) {
        load();
        list.remove(a);
        save();
    }

    private static Account find(String uuid) {
        String u = uuid.replace("-", "");
        for (Account a : list) if (a.uuid.equalsIgnoreCase(u)) return a;
        return null;
    }

    // ------------------------------------------------------------------ file

    private static File file() {
        return new File(new File(Minecraft.getMinecraft().mcDataDir, "config"), "fzclient-accounts.json");
    }

    /** The file could not be read at all: it is copied to .bad before the first save overwrites it. */
    private static boolean loadFailed;
    /** The file load() read (the main file, or the .tmp left by a save that stopped before the rename). */
    private static File loadedFrom;

    private static File tmpFile(File f) {
        return new File(f.getParentFile(), f.getName() + ".tmp");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        File f = file();
        if (!f.isFile()) {
            // a save that stopped between writing the .tmp and the rename: the .tmp has the accounts
            File tmp = tmpFile(f);
            if (!tmp.isFile()) return;
            f = tmp;
        }
        loadedFrom = f;
        Reader r = null;
        try {
            r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8);
            JsonObject root = new JsonParser().parse(r).getAsJsonObject();
            for (JsonElement e : root.getAsJsonArray("accounts")) {
                try {
                    JsonObject o = e.getAsJsonObject();
                    Account a = new Account(o.get("type").getAsString(), o.get("name").getAsString(), o.get("uuid").getAsString());
                    if (o.has("refresh")) a.refreshSealed = o.get("refresh").getAsString();
                    list.add(a);
                } catch (Exception bad) {
                    // one broken entry: skip it, keep the others
                    System.err.println("[FzClient] Skipped a broken account entry: " + bad);
                }
            }
        } catch (Exception e) {
            loadFailed = true;
            System.err.println("[FzClient] Could not read accounts: " + e);
        } finally {
            try { if (r != null) r.close(); } catch (Exception ignored) { }
        }
    }

    /** Keeps a copy of an unreadable accounts file (once) so the next save does not wipe it for good. */
    private static void backupUnreadable() {
        if (!loadFailed) return;
        loadFailed = false;
        File src = loadedFrom;
        if (src == null || !src.isFile()) return;
        File bad = new File(file().getParentFile(), file().getName() + ".bad");
        try {
            java.nio.file.Files.copy(src.toPath(), bad.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            System.err.println("[FzClient] Could not keep the unreadable accounts file: " + e);
        }
    }

    private static void save() {
        JsonArray arr = new JsonArray();
        for (Account a : list) {
            JsonObject o = new JsonObject();
            o.addProperty("type", a.type);
            o.addProperty("name", a.name);
            o.addProperty("uuid", a.uuid);
            if (a.refreshSealed != null) o.addProperty("refresh", a.refreshSealed);
            arr.add(o);
        }
        JsonObject root = new JsonObject();
        root.add("accounts", arr);
        File f = file();
        f.getParentFile().mkdirs();
        File tmp = tmpFile(f);
        backupUnreadable();   // before the .tmp (maybe the file that was read) is written over
        try {
            OutputStream out = new FileOutputStream(tmp);
            try {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            // replace in one step: the old file stays until the new one is in place
            try {
                java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.io.IOException atomicFailed) {
                java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            System.err.println("[FzClient] Could not save accounts: " + e);
        }
    }
}
