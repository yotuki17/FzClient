package dev.fzkc.fzhud.feature;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.stats.Denick;
import dev.fzkc.fzhud.stats.Stats;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.PositionedSound;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.File;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Watchlist: players you pick yourself (/watch add name). When one of them is in the same lobby or game (tab list or
 * the players around you), FzClient tells you in the chat, with a sound and a title, and the "Watchlist" HUD lists
 * them while they stay. Players are matched by UUID, so a name change doesn't lose them; with the Overlay's denick on,
 * a nick that turned out to be someone on the list counts too.
 * Stored in config/fzclient-watchlist.json.
 */
public final class Watchlist {
    // ------------------------------------------------------------------ the list

    static final class Entry {
        String name, note;
        UUID id;   // null until Mojang has answered

        Entry(String name, UUID id, String note) {
            this.name = name;
            this.id = id;
            this.note = note == null ? "" : note;
        }
    }

    /** By lower-cased name, in the order they were added. */
    private static final Map<String, Entry> LIST = new LinkedHashMap<String, Entry>();
    private static boolean loaded;

    private static File file() {
        return new File(new File(Minecraft.getMinecraft().mcDataDir, "config"), "fzclient-watchlist.json");
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        File f = file();
        if (!f.exists()) return;
        try (Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            JsonElement root = new JsonParser().parse(r);
            if (!root.isJsonArray()) return;
            for (JsonElement el : root.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String name = o.has("name") ? o.get("name").getAsString() : null;
                if (name == null || name.isEmpty()) continue;
                UUID id = null;
                try { if (o.has("uuid")) id = UUID.fromString(o.get("uuid").getAsString()); } catch (IllegalArgumentException ignored) { }
                String note = o.has("note") ? o.get("note").getAsString() : "";
                LIST.put(name.toLowerCase(Locale.ROOT), new Entry(name, id, note));
            }
        } catch (Exception e) {
            System.err.println("[FzClient] Could not read the watchlist: " + e);
        }
    }

    private static synchronized void save() {
        JsonArray arr = new JsonArray();
        for (Entry e : LIST.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", e.name);
            if (e.id != null) o.addProperty("uuid", e.id.toString());
            if (!e.note.isEmpty()) o.addProperty("note", e.note);
            arr.add(o);
        }
        FILE.write(arr.toString());
    }

    private static final dev.fzkc.fzhud.util.FileJobs.Newest<String> FILE = new dev.fzkc.fzhud.util.FileJobs.Newest<String>(Watchlist::write);

    /** While the game starts: the list is read in the background, not at the first look at the players of a lobby. */
    public static void readAhead() { dev.fzkc.fzhud.util.FileJobs.run(Watchlist::load); }

    private static void write(String json) {
        File f = file();
        try {
            f.getParentFile().mkdirs();
            File tmp = new File(f.getPath() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp.toPath(), StandardCharsets.UTF_8)) {
                w.write(json);
            }
            dev.fzkc.fzhud.util.FileJobs.replace(tmp, f);
        } catch (Exception e) {
            System.err.println("[FzClient] Could not save the watchlist: " + e);
        }
    }

    // ------------------------------------------------------------------ who is here

    /** Watched players in this lobby / game right now: list key -> the name they are shown with. */
    private static final Map<String, String> PRESENT = new LinkedHashMap<String, String>();
    /** Scans in a row a present player was not seen (they count as gone after a few, the tab list flickers). */
    private static final Map<String, Integer> MISSING = new LinkedHashMap<String, Integer>();
    private static final int GONE_AFTER = 3;
    private Object world;
    private long worldAt;
    private int ticks;
    private static String hud;

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != world) {   // new lobby / game: everyone is announced again for this one
            world = mc.theWorld;
            worldAt = System.currentTimeMillis();
            PRESENT.clear();
            MISSING.clear();
            hud = null;
        }
        if (++ticks % 10 != 0) return;   // twice a second is plenty
        if (!usable() || mc.theWorld == null || mc.thePlayer == null || mc.thePlayer.sendQueue == null) return;
        load();
        fillIds();
        if (LIST.isEmpty()) return;
        // the tab list arrives in pieces right after a world change: wait a moment so it's one message, not five
        if (System.currentTimeMillis() - worldAt < 1500L) return;

        Map<String, Seen> now = scan(mc);
        for (Map.Entry<String, Seen> s : now.entrySet()) {
            MISSING.remove(s.getKey());
            if (!PRESENT.containsKey(s.getKey())) alert(mc, LIST.get(s.getKey()), s.getValue());
            PRESENT.put(s.getKey(), s.getValue().shown);
        }
        for (String key : new ArrayList<String>(PRESENT.keySet())) {
            if (now.containsKey(key)) continue;
            int miss = MISSING.containsKey(key) ? MISSING.get(key) + 1 : 1;
            if (miss < GONE_AFTER) {
                MISSING.put(key, miss);
                continue;
            }
            MISSING.remove(key);
            String shown = PRESENT.remove(key);
            Entry e = LIST.get(key);
            if (Modules.watchLeave.get() && e != null) {
                say(mc, "§7" + Lang.t("いなくなりました") + ": §f" + shown);
            }
        }
        hud = null;
    }

    /** One watched player found, and how they show up here. */
    private static final class Seen {
        final String shown;      // the name in the tab list (a nick when denicked)
        final String team;       // their name in team colour, or null
        final boolean nick;

        Seen(String shown, String team, boolean nick) {
            this.shown = shown;
            this.team = team;
            this.nick = nick;
        }
    }

    private static Map<String, Seen> scan(Minecraft mc) {
        Map<String, Seen> out = new LinkedHashMap<String, Seen>();
        String me = mc.thePlayer.getName();
        for (NetworkPlayerInfo info : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
            if (info == null || info.getGameProfile() == null) continue;
            String name = info.getGameProfile().getName();
            UUID id = info.getGameProfile().getId();
            if (name == null || name.equalsIgnoreCase(me)) continue;
            String team = ScorePlayerTeam.formatPlayerName(info.getPlayerTeam(), name);
            boolean nick = Denick.isNick(info);
            Entry e = nick ? null : match(id, name);
            if (e == null && nick && Modules.watchDenick.get()) {
                Denick.Real real = Denick.real(name);
                if (real != null) e = match(real.id, real.name);
            }
            if (e == null) continue;
            String key = e.name.toLowerCase(Locale.ROOT);
            if (!nick) learn(e, id, name);
            if (!out.containsKey(key)) out.put(key, new Seen(name, team, nick));
        }
        // servers that hide the tab list still show the players around you
        for (EntityPlayer p : new ArrayList<EntityPlayer>(mc.theWorld.playerEntities)) {
            if (p == mc.thePlayer) continue;
            String name = p.getName();
            UUID id = p.getGameProfile() == null ? null : p.getGameProfile().getId();
            if (id != null && id.version() == 1) continue;   // a nick: only the tab list check above handles those
            Entry e = match(id, name);
            if (e == null) continue;
            String key = e.name.toLowerCase(Locale.ROOT);
            if (!out.containsKey(key)) out.put(key, new Seen(name, null, false));
        }
        return out;
    }

    /** The list entry for this player: by UUID when we know it, else by name (only for real accounts). */
    private static Entry match(UUID id, String name) {
        if (id != null) {
            for (Entry e : LIST.values()) if (id.equals(e.id)) return e;
        }
        if (name == null) return null;
        Entry e = LIST.get(name.toLowerCase(Locale.ROOT));
        if (e == null) return null;
        // a known UUID that differs means another account took this name: not them
        if (e.id != null && id != null && id.version() == 4 && !id.equals(e.id)) return null;
        return e;
    }

    /** Seen for real: remember the UUID, and follow a name change. */
    private static void learn(Entry e, UUID id, String name) {
        boolean changed = false;
        if (e.id == null && id != null && id.version() == 4) {
            e.id = id;
            changed = true;
        }
        if (id != null && id.equals(e.id) && !e.name.equals(name)) {
            synchronized (Watchlist.class) {
                LIST.remove(e.name.toLowerCase(Locale.ROOT));
                e.name = name;
                LIST.put(name.toLowerCase(Locale.ROOT), e);
            }
            changed = true;
        }
        if (changed) save();
    }

    /** Asks Mojang (in the background, through the Overlay's lookup) for the UUIDs we don't have yet. */
    private void fillIds() {
        if (ticks % 40 != 0) return;
        boolean changed = false;
        for (Entry e : LIST.values()) {
            if (e.id != null) continue;
            UUID id = StatsApi.uuidOf(e.name);
            if (id != null && id.version() == 4) {
                e.id = id;
                changed = true;
            }
        }
        if (changed) save();
    }

    private static void alert(Minecraft mc, Entry e, Seen s) {
        if (e == null) return;
        String where = Stats.lobby ? Lang.t("このロビーにいます") : Lang.t("この試合にいます");
        String who = s.team != null && !s.team.isEmpty() ? s.team : "§f" + s.shown;
        StringBuilder line = new StringBuilder("§c§l⚠ §r").append(who).append(" §7").append(where);
        if (s.nick) line.append(" §8(").append(Lang.t("ニック")).append(": ").append(s.shown).append(" → ").append(e.name).append(")");
        if (!e.note.isEmpty()) line.append(" §8- §e").append(e.note);
        say(mc, line.toString());
        if (Modules.watchTitle.get()) {
            mc.ingameGUI.displayTitle(null, null, 5, 50, 15);   // timings first, then the texts
            mc.ingameGUI.displayTitle(null, "§7" + where + (e.note.isEmpty() ? "" : " §8- §e" + e.note), -1, -1, -1);
            mc.ingameGUI.displayTitle("§c⚠ " + who, null, -1, -1, -1);
        }
        if (Modules.watchSound.get()) {
            mc.getSoundHandler().playSound(new Ping(new ResourceLocation("note.pling"), Modules.watchVolume.get(), 1.2f));
            mc.getSoundHandler().playSound(new Ping(new ResourceLocation("note.pling"), Modules.watchVolume.get(), 1.8f));
        }
    }

    // ------------------------------------------------------------------ chat

    /**
     * A watched player talking in the chat (also from another lobby: party, guild, DMs): a warning like the Overlay's
     * tag warning, once per player per world. Not in the HUD, which is for players who are here.
     */
    public static final class ChatWatch {
        private Object world;
        private final java.util.Set<String> warned = new java.util.HashSet<String>();

        @SubscribeEvent(priority = net.minecraftforge.fml.common.eventhandler.EventPriority.LOW)
        public void onChat(net.minecraftforge.client.event.ClientChatReceivedEvent event) {
            if (event.type == 2 || event.isCanceled()) return;   // held messages come back later (ChatStats reposts them)
            if (!usable() || !Modules.watchChat.get()) return;
            Minecraft mc = Minecraft.getMinecraft();
            if (mc.thePlayer == null || mc.thePlayer.sendQueue == null) return;
            String plain = net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
            String name = dev.fzkc.fzhud.stats.ChatStats.speaker(plain);
            if (name == null || name.equalsIgnoreCase(mc.thePlayer.getName())) return;
            load();
            if (LIST.isEmpty()) return;
            // the real account when the speaker is in the tab list (a nick: the denicked name, as in the tab check)
            NetworkPlayerInfo info = mc.thePlayer.sendQueue.getPlayerInfo(name);
            UUID id = info != null && info.getGameProfile() != null ? info.getGameProfile().getId() : null;
            boolean nick = info != null && Denick.isNick(info);
            Entry e = nick ? null : match(id, name);
            if (e == null && (nick || info == null) && Modules.watchDenick.get()) {
                Denick.Real real = Denick.real(name);
                if (real != null) e = match(real.id, real.name);
                if (e != null) nick = true;
            }
            if (e == null) return;
            String key = e.name.toLowerCase(Locale.ROOT);
            if (mc.theWorld != world) {
                world = mc.theWorld;
                warned.clear();
            }
            if (PRESENT.containsKey(key) || !warned.add(key)) return;   // already announced in this world
            StringBuilder line = new StringBuilder("§c§l⚠ §f").append(name).append(" §7").append(Lang.t("がチャットで発言しました"));
            if (nick) line.append(" §8(").append(Lang.t("ニック")).append(": ").append(name).append(" → ").append(e.name).append(")");
            if (!e.note.isEmpty()) line.append(" §8- §e").append(e.note);
            say(mc, line.toString());
            if (Modules.watchSound.get()) {
                mc.getSoundHandler().playSound(new Ping(new ResourceLocation("note.pling"), Modules.watchVolume.get(), 1.2f));
                mc.getSoundHandler().playSound(new Ping(new ResourceLocation("note.pling"), Modules.watchVolume.get(), 1.8f));
            }
        }
    }

    private static final class Ping extends PositionedSound {
        Ping(ResourceLocation loc, float volume, float pitch) {
            super(loc);
            this.volume = volume;
            this.pitch = pitch;
            this.attenuationType = ISound.AttenuationType.NONE;
        }
    }

    private static void say(Minecraft mc, String text) {
        if (mc.thePlayer == null) return;
        mc.thePlayer.addChatMessage(new ChatComponentText("§8[§cWatch§8]§r " + text));
    }

    // ------------------------------------------------------------------ HUD

    /** "Name, Name2" for the Watchlist HUD. */
    public static String hudText() {
        if (hud == null) {
            StringBuilder sb = new StringBuilder();
            for (String shown : PRESENT.values()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(shown);
            }
            hud = sb.toString();
        }
        return hud;
    }

    public static boolean hudVisible() {
        return usable() && !PRESENT.isEmpty();
    }

    /** On (for everyone; it was tester-only at first). */
    public static boolean usable() {
        return Modules.watchlist.enabled;
    }

    // ------------------------------------------------------------------ for the tab list, /pv and the party check

    /** The list entry for this player ({note} with the name it is listed under), or null. */
    private static Entry find(UUID id, String name) {
        if (!usable()) return null;
        load();
        if (LIST.isEmpty()) return null;
        synchronized (Watchlist.class) {
            return match(id, name);
        }
    }

    /** True when this player (real account) is on the list. */
    public static boolean listed(UUID id, String name) {
        return find(id, name) != null;
    }

    /** The note for this player ("" when there is none), or null when they are not on the list. */
    public static String note(UUID id, String name) {
        Entry e = find(id, name);
        return e == null ? null : e.note;
    }

    /**
     * " [WL] note" after a name in the tab list ("" for everyone else). A nick counts once denicked, like the alert.
     */
    public static String tabLabel(NetworkPlayerInfo info) {
        if (!Modules.watchTab.get() || info == null || info.getGameProfile() == null) return "";
        String name = info.getGameProfile().getName();
        UUID id = info.getGameProfile().getId();
        Entry e;
        if (Denick.isNick(info)) {
            Denick.Real real = Modules.watchDenick.get() ? Denick.real(name) : null;
            e = real == null ? null : find(real.id, real.name);
        } else {
            e = find(id, name);
        }
        if (e == null) return "";
        String note = e.note.length() > 24 ? e.note.substring(0, 23) + "…" : e.note;
        return " §8[§cWL§8]" + (note.isEmpty() ? "" : " §e" + note);
    }

    /** The /pv line ("Watchlist - note"), or null when the player is not on the list or the setting is off. */
    public static String pvText(UUID id, String name) {
        if (!Modules.watchTab.get()) return null;
        String note = note(id, name);
        if (note == null) return null;
        return "§c" + Lang.t("ウォッチリスト") + (note.isEmpty() ? "" : " §8- §e" + note);
    }

    // ------------------------------------------------------------------ /watch import

    /** The file /watch import reads when no file is named (one name or UUID per line, a note may follow). */
    static File importFile(String name) {
        File dir = new File(Minecraft.getMinecraft().mcDataDir, "config");
        if (name == null || name.isEmpty()) return new File(dir, "fzclient-watchlist-import.txt");
        // only a file name inside the config folder (no folders, no paths elsewhere)
        String clean = new File(name).getName();
        return new File(dir, clean);
    }

    /** One line of an import file read: {name or null, uuid or null, note}. */
    static Object[] parseLine(String raw) {
        String line = raw.trim();
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return null;
        String first, rest;
        int cut = -1;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == ' ' || c == '\t' || c == ',' || c == ';') { cut = i; break; }
        }
        first = cut < 0 ? line : line.substring(0, cut);
        rest = cut < 0 ? "" : line.substring(cut + 1).replaceFirst("^[\\s,;]+", "").trim();
        if (rest.length() > 64) rest = rest.substring(0, 64);
        String hex = first.replace("-", "");
        if (hex.matches("[0-9a-fA-F]{32}")) {
            UUID id = UUID.fromString(hex.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
            return new Object[]{null, id, rest};
        }
        if (first.matches("\\w{1,16}")) return new Object[]{first, null, rest};
        return new Object[]{null, null, null};   // not a player
    }

    /**
     * Adds every player of the file (in the background: UUIDs need Mojang for the name). Names already listed keep
     * their entry (a note in the file is added when they had none). Tells the result in the chat.
     */
    static void importFrom(final Minecraft mc, final File f) {
        if (!f.isFile()) {
            say(mc, "§c" + Lang.t("ファイルがありません") + ": §7config/" + f.getName()
                    + " §8(" + Lang.t("1 行に 1 人、名前か UUID。後ろにメモも書けます") + ")");
            return;
        }
        final List<String> lines;
        try {
            lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            say(mc, "§c" + Lang.t("ファイルを読めませんでした") + ": " + e.getMessage());
            return;
        }
        say(mc, "§7" + Lang.f("{0} を読み込んでいます…", f.getName()));
        Thread t = new Thread(() -> {
            final List<Object[]> found = new ArrayList<Object[]>();
            int bad = 0;
            for (String raw : lines) {
                if (found.size() >= 500) break;
                Object[] p = parseLine(raw.replace("﻿", ""));
                if (p == null) continue;
                if (p[0] == null && p[1] == null) { bad++; continue; }
                if (p[0] == null) {
                    String n = nameOfId((UUID) p[1]);
                    if (n == null) { bad++; continue; }
                    p[0] = n;
                }
                found.add(p);
            }
            final int skipped = bad;
            mc.addScheduledTask(() -> {
                int added = 0, had = 0;
                synchronized (Watchlist.class) {
                    load();
                    for (Object[] p : found) {
                        String name = (String) p[0], note = (String) p[2];
                        String key = name.toLowerCase(Locale.ROOT);
                        Entry old = LIST.get(key);
                        if (old == null && p[1] != null) old = match((UUID) p[1], null);
                        if (old != null) {
                            if (old.note.isEmpty() && note != null && !note.isEmpty()) old.note = note;
                            if (old.id == null && p[1] != null) old.id = (UUID) p[1];
                            had++;
                            continue;
                        }
                        LIST.put(key, new Entry(name, (UUID) p[1], note));
                        PRESENT.remove(key);
                        added++;
                    }
                }
                save();
                hud = null;
                say(mc, "§a" + Lang.f("{0} 人を追加しました", added) + " §7(" + Lang.f("前からいた人 {0}", had)
                        + (skipped > 0 ? ", " + Lang.f("読めなかった行 {0}", skipped) : "") + ")");
            });
        }, "FzClient-WatchImport");
        t.setDaemon(true);
        t.start();
    }

    /** DevTest: the name for a UUID used by the import instead of Mojang (null = ask Mojang). */
    public static volatile Map<UUID, String> devNames;

    /** The current name of an account (Mojang's session server), or null. Off the game thread. */
    private static String nameOfId(UUID id) {
        Map<UUID, String> dev = devNames;
        if (dev != null) return dev.get(id);
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                    "https://sessionserver.mojang.com/session/minecraft/profile/" + id.toString().replace("-", "")).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "FzClient/" + Branding.VERSION);
            if (c.getResponseCode() != 200) return null;
            try (Reader r = new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8)) {
                JsonObject o = new JsonParser().parse(r).getAsJsonObject();
                String n = o.has("name") ? o.get("name").getAsString() : null;
                return n != null && n.matches("\\w{1,16}") ? n : null;
            } finally {
                Thread.sleep(200);   // a big file: Mojang is not asked too fast
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** DevTest: the list as "name|uuid|note" lines, and a way to empty it (the test's own config only). */
    public static synchronized List<String> devDump() {
        load();
        List<String> out = new ArrayList<String>();
        for (Entry e : LIST.values()) out.add(e.name + "|" + e.id + "|" + e.note);
        return out;
    }

    public static synchronized void devClear() {
        load();
        LIST.clear();
        PRESENT.clear();
        MISSING.clear();
        hud = null;
        save();
    }

    /** The names on the list (for tab completion elsewhere). */
    public static synchronized List<String> names() {
        load();
        List<String> out = new ArrayList<String>();
        for (Entry e : LIST.values()) out.add(e.name);
        return out;
    }

    // ------------------------------------------------------------------ /watch

    public static class Command extends CommandBase {
        @Override public String getCommandName() { return "watch"; }

        @Override public List<String> getCommandAliases() { return Collections.singletonList("fzwatch"); }

        @Override public String getCommandUsage(ICommandSender sender) { return "/watch <add|remove|list|note|where|import> [name] [memo]"; }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
            if (args.length == 1) {
                if (dev.fzkc.fzhud.integration.FzUsers.tester())   // where stays tester-only
                    return getListOfStringsMatchingLastWord(args, "add", "remove", "list", "note", "where", "import");
                return getListOfStringsMatchingLastWord(args, "add", "remove", "list", "note", "import");
            }
            if (args.length == 2) {
                String sub = args[0].toLowerCase(Locale.ROOT);
                load();
                if (sub.equals("remove") || sub.equals("rm") || sub.equals("note") || sub.equals("where")) {
                    List<String> names = new ArrayList<String>();
                    for (Entry e : LIST.values()) names.add(e.name);
                    return getListOfStringsMatchingLastWord(args, names.toArray(new String[0]));
                }
                if (sub.equals("add")) {
                    Minecraft mc = Minecraft.getMinecraft();
                    List<String> names = new ArrayList<String>();
                    if (mc.thePlayer != null && mc.thePlayer.sendQueue != null) {
                        for (NetworkPlayerInfo i : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
                            String n = i.getGameProfile().getName();
                            if (n != null && n.matches("\\w{1,16}")) names.add(n);
                        }
                    }
                    return getListOfStringsMatchingLastWord(args, names.toArray(new String[0]));
                }
            }
            return null;
        }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            Minecraft mc = Minecraft.getMinecraft();
            load();
            String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("add") && args.length >= 2) {
                String name = args[1];
                if (!name.matches("\\w{1,16}")) {
                    say(mc, "§c" + Lang.t("名前が正しくありません") + ": " + name);
                    return;
                }
                String note = args.length > 2 ? buildString(args, 2) : "";
                String key = name.toLowerCase(Locale.ROOT);
                synchronized (Watchlist.class) {
                    Entry old = LIST.get(key);
                    if (old != null) {
                        if (!note.isEmpty()) old.note = note;
                    } else {
                        UUID id = StatsApi.uuidOf(name);   // from the tab list right away, else Mojang in the background
                        LIST.put(key, new Entry(name, id != null && id.version() == 4 ? id : null, note));
                    }
                }
                save();
                say(mc, "§a" + Lang.t("追加しました") + ": §f" + name + (note.isEmpty() ? "" : " §8- §e" + note));
                if (!Modules.watchlist.enabled) say(mc, "§7" + Lang.t("Watchlist がオフです。メニューの Hypixel → Watchlist でオンにしてください"));
                PRESENT.remove(key);   // already here? announced on the next scan
            } else if ((sub.equals("remove") || sub.equals("rm") || sub.equals("del")) && args.length >= 2) {
                String key = args[1].toLowerCase(Locale.ROOT);
                Entry e;
                synchronized (Watchlist.class) { e = LIST.remove(key); }
                if (e == null) {
                    say(mc, "§c" + Lang.t("リストにいません") + ": " + args[1]);
                    return;
                }
                PRESENT.remove(key);
                MISSING.remove(key);
                hud = null;
                save();
                say(mc, "§e" + Lang.t("外しました") + ": §f" + e.name);
            } else if (sub.equals("note") && args.length >= 2) {
                Entry e = LIST.get(args[1].toLowerCase(Locale.ROOT));
                if (e == null) {
                    say(mc, "§c" + Lang.t("リストにいません") + ": " + args[1]);
                    return;
                }
                e.note = args.length > 2 ? buildString(args, 2) : "";
                save();
                say(mc, "§a" + Lang.t("メモを変えました") + ": §f" + e.name + (e.note.isEmpty() ? "" : " §8- §e" + e.note));
            } else if (sub.equals("where")) {
                if (args.length >= 2) {
                    dev.fzkc.fzhud.stats.PlayerStatus.show(args[1]);
                    return;
                }
                if (LIST.isEmpty()) {
                    say(mc, "§7" + Lang.t("リストは空です") + "  §8(/watch add <" + Lang.t("名前") + ">)");
                    return;
                }
                // checked once here, so a non-tester (or no key) gets one error line, not one per name
                if (!dev.fzkc.fzhud.stats.PlayerStatus.canLookUp()) return;
                int n = 0;
                for (String name : names()) {
                    if (n++ >= 10) {   // 3 Hypixel requests each: keep well under the key's limit
                        say(mc, "§7" + Lang.t("多いので最初の 10 人だけ調べます"));
                        break;
                    }
                    dev.fzkc.fzhud.stats.PlayerStatus.show(name);
                }
            } else if (sub.equals("list")) {
                list(mc);
            } else if (sub.equals("import")) {
                importFrom(mc, importFile(args.length >= 2 ? args[1] : null));
            } else {
                say(mc, "§7/watch add <" + Lang.t("名前") + "> [" + Lang.t("メモ") + "]  §8|  §7/watch remove <" + Lang.t("名前")
                        + ">  §8|  §7/watch note <" + Lang.t("名前") + "> [" + Lang.t("メモ") + "]  §8|  §7/watch list  §8|  §7/watch import ["
                        + Lang.t("ファイル") + "]");
            }
        }

        private static void list(Minecraft mc) {
            if (LIST.isEmpty()) {
                say(mc, "§7" + Lang.t("リストは空です") + "  §8(/watch add <" + Lang.t("名前") + ">)");
                return;
            }
            say(mc, "§7" + Lang.t("ウォッチリスト") + " (" + LIST.size() + ")");
            for (Entry e : LIST.values()) {
                boolean here = PRESENT.containsKey(e.name.toLowerCase(Locale.ROOT));
                ChatComponentText line = new ChatComponentText("§8 ▸ " + (here ? "§c● " : "§8○ ") + "§f" + e.name
                        + (e.note.isEmpty() ? "" : " §8- §e" + e.note) + (here ? " §c" + Lang.t("ここにいる") : ""));
                line.setChatStyle(new ChatStyle()
                        .setChatClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/watch remove " + e.name))
                        .setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ChatComponentText(Lang.t("クリックで外すコマンドを入れる")))));
                mc.thePlayer.addChatMessage(line);
            }
        }
    }
}
