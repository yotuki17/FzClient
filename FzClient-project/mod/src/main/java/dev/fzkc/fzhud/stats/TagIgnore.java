package dev.fzkc.fzhud.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;

import java.io.File;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Players whose tags you do not want to hear about (/tagignore add name): a friend with an old or wrong tag. Their
 * tags give no sound, no chat warning, no party warning and no badge in the tab list; /pv still shows them.
 * Matched by UUID (a name change keeps them), stored in config/fzclient-tagignore.json.
 */
public final class TagIgnore {
    private TagIgnore() {}

    private static final class Entry {
        String name;
        UUID id;

        Entry(String name, UUID id) {
            this.name = name;
            this.id = id;
        }
    }

    /** By lower-cased name. */
    private static final Map<String, Entry> LIST = new LinkedHashMap<>();
    private static boolean loaded;

    private static File file() {
        return new File(new File(Minecraft.getMinecraft().mcDataDir, "config"), "fzclient-tagignore.json");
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
                String name = PlayerData.str(o, "name");
                if (name == null || name.isEmpty()) continue;
                UUID id = null;
                try { if (o.has("uuid")) id = UUID.fromString(o.get("uuid").getAsString()); } catch (IllegalArgumentException ignored) { }
                LIST.put(name.toLowerCase(Locale.ROOT), new Entry(name, id));
            }
        } catch (Exception e) {
            System.err.println("[FzClient] Could not read the tag ignore list: " + e);
        }
    }

    private static synchronized void save() {
        JsonArray arr = new JsonArray();
        for (Entry e : LIST.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", e.name);
            if (e.id != null) o.addProperty("uuid", e.id.toString());
            arr.add(o);
        }
        FILE.write(arr.toString());
    }

    private static final dev.fzkc.fzhud.util.FileJobs.Newest<String> FILE = new dev.fzkc.fzhud.util.FileJobs.Newest<String>(TagIgnore::write);

    /** While the game starts: the list is read in the background, not at the first look at the players of a lobby. */
    public static void readAhead() { dev.fzkc.fzhud.util.FileJobs.run(TagIgnore::load); }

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
            System.err.println("[FzClient] Could not save the tag ignore list: " + e);
        }
    }

    /** True when the tags of this player (their real account) should not be announced. */
    public static synchronized boolean ignored(UUID id) {
        if (id == null) return false;
        load();
        if (LIST.isEmpty()) return false;
        for (Entry e : LIST.values()) {
            if (id.equals(e.id)) return true;
        }
        // listed before the UUID was known: look it up by the name in the tab list / Mojang's answer
        for (Entry e : LIST.values()) {
            if (e.id != null) continue;
            UUID u = StatsApi.uuidOf(e.name);
            if (u != null && u.version() == 4) {
                e.id = u;
                save();
                if (u.equals(id)) return true;
            }
        }
        return false;
    }

    public static synchronized List<String> names() {
        load();
        List<String> out = new ArrayList<>();
        for (Entry e : LIST.values()) out.add(e.name);
        return out;
    }

    /** DevTest: empties the list (the test game's own config). */
    public static synchronized void devClear() {
        load();
        LIST.clear();
        save();
    }

    /** DevTest: adds a player with a known UUID. */
    public static synchronized void devAdd(String name, UUID id) {
        load();
        LIST.put(name.toLowerCase(Locale.ROOT), new Entry(name, id));
        save();
    }

    private static void say(String text) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText("§8[§bFzClient§8]§r " + text));
    }

    // ------------------------------------------------------------------ /tagignore

    public static final class Command extends CommandBase {
        @Override public String getCommandName() { return "tagignore"; }

        @Override public String getCommandUsage(ICommandSender sender) { return "/tagignore <add|remove|list> [name]"; }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
            if (args.length == 1) return getListOfStringsMatchingLastWord(args, "add", "remove", "list");
            if (args.length == 2) {
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("remove") || sub.equals("rm")) return getListOfStringsMatchingLastWord(args, names().toArray(new String[0]));
                if (sub.equals("add")) {
                    Minecraft mc = Minecraft.getMinecraft();
                    List<String> names = new ArrayList<>();
                    if (mc.thePlayer != null && mc.thePlayer.sendQueue != null) {
                        for (NetworkPlayerInfo i : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
                            String n = i.getGameProfile().getName();
                            if (n != null && n.matches("\\w{1,16}")) names.add(n);
                        }
                    }
                    for (String p : dev.fzkc.fzhud.chat.KnownNames.partyNames()) if (!names.contains(p)) names.add(p);
                    return getListOfStringsMatchingLastWord(args, names.toArray(new String[0]));
                }
            }
            return null;
        }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("add") && args.length >= 2) {
                String name = args[1];
                if (!name.matches("\\w{1,16}")) {
                    say("§c" + Lang.t("名前が正しくありません") + ": " + name);
                    return;
                }
                synchronized (TagIgnore.class) {
                    load();
                    String key = name.toLowerCase(Locale.ROOT);
                    if (!LIST.containsKey(key)) {
                        UUID id = StatsApi.uuidOf(name);   // the tab list right away, else Mojang in the background
                        LIST.put(key, new Entry(name, id != null && id.version() == 4 ? id : null));
                        save();
                    }
                }
                say("§a" + Lang.t("タグの通知を出さない人に追加しました") + ": §f" + name + " §8(" + Lang.t("/pv では今まで通り出ます") + ")");
            } else if ((sub.equals("remove") || sub.equals("rm") || sub.equals("del")) && args.length >= 2) {
                Entry e;
                synchronized (TagIgnore.class) {
                    load();
                    e = LIST.remove(args[1].toLowerCase(Locale.ROOT));
                    if (e != null) save();
                }
                say(e == null ? "§c" + Lang.t("リストにいません") + ": " + args[1] : "§e" + Lang.t("外しました") + ": §f" + e.name);
            } else if (sub.equals("list")) {
                List<String> n = names();
                if (n.isEmpty()) {
                    say("§7" + Lang.t("タグの通知を出さない人はいません") + "  §8(/tagignore add <" + Lang.t("名前") + ">)");
                } else {
                    say("§7" + Lang.t("タグの通知を出さない人") + " (" + n.size() + "): §f" + String.join("§7, §f", n));
                }
            } else {
                say("§7/tagignore add <" + Lang.t("名前") + ">  §8|  §7/tagignore remove <" + Lang.t("名前") + ">  §8|  §7/tagignore list");
            }
        }
    }
}
