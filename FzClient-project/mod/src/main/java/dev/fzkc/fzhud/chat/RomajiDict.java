package dev.fzkc.fzhud.chat;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;

import java.io.BufferedReader;
import java.io.File;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Your own words for the romaji conversion (/jdict add kusa 草): a typed word becomes exactly this text, and is not
 * sent to Google's kanji conversion, so names, slang and words Google gets wrong come out the way you want.
 * "typed = typed" (/jdict keep sore) means the word is never converted.
 * <p>
 * Whole words only, case does not matter. Used for what you send (chat box, separate input box) and for other
 * people's romaji shown as Japanese. Stored in config/fzclient-romaji-dict.txt as "typed = output" lines (UTF-8),
 * so it can also be edited in Notepad (/jdict open), where the IME works; saved edits apply within a second.
 */
public final class RomajiDict {
    private RomajiDict() {}

    static final int MAX_ENTRIES = 500;
    static final int MAX_KEY = 32;
    static final int MAX_OUTPUT = 100;

    /** Lower-cased typed word -> output. Replaced as a whole on every change, so other threads can read it freely. */
    private static volatile Map<String, String> MAP = Collections.emptyMap();
    private static volatile boolean loaded;
    private static volatile long loadedMtime = -1, lastCheck;

    private static File file() {
        return new File(new File(Minecraft.getMinecraft().mcDataDir, "config"), "fzclient-romaji-dict.txt");
    }

    /** DevTest: where the dictionary is stored. */
    public static File devFile() { return file(); }

    static boolean active() { return Modules.translate.enabled && Modules.romajiDict.get(); }

    /** A word someone could type: letters, digits, ' - _ and at least one letter. */
    static boolean validKey(String k) {
        return k != null && !k.isEmpty() && k.length() <= MAX_KEY && k.matches("[a-z0-9'_-]+") && k.matches(".*[a-z].*")
                && ".,!?~".indexOf(k.charAt(k.length() - 1)) < 0;
    }

    static boolean validOutput(String v) {
        return v != null && v.length() <= MAX_OUTPUT && v.indexOf('§') < 0 && v.indexOf('\n') < 0 && v.indexOf('\r') < 0;
    }

    /** The output for one typed word (without its trailing punctuation), or null when it is not in the dictionary. */
    static String lookup(String core) {
        if (core == null || core.isEmpty() || !active()) return null;
        maybeReload();
        Map<String, String> m = MAP;
        return m.isEmpty() ? null : m.get(core.toLowerCase(Locale.ROOT));
    }

    /** Picks up hand edits of the file; at most once a second (the chat preview asks every frame). */
    private static void maybeReload() {
        long now = System.currentTimeMillis();
        if (loaded && now - lastCheck < 1000) return;
        lastCheck = now;
        File f = file();
        long mt = f.exists() ? f.lastModified() : 0;
        if (loaded && mt == loadedMtime) return;
        load();
    }

    private static synchronized void load() {
        File f = file();
        Map<String, String> m = new LinkedHashMap<>();
        int skipped = 0;
        if (f.exists()) {
            try (BufferedReader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
                String line;
                boolean first = true;
                while ((line = r.readLine()) != null) {
                    if (first && line.startsWith("\uFEFF")) line = line.substring(1);   // Notepad may save a BOM
                    first = false;
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("#") || t.startsWith("//")) continue;
                    int eq = t.indexOf('=');
                    String k = (eq < 0 ? t : t.substring(0, eq)).trim().toLowerCase(Locale.ROOT);
                    String v = eq < 0 ? "" : t.substring(eq + 1).trim();
                    if (!validKey(k) || !validOutput(v) || (m.size() >= MAX_ENTRIES && !m.containsKey(k))) {
                        skipped++;
                        continue;
                    }
                    m.remove(k);   // the same word twice: the last line wins (and keeps its place)
                    m.put(k, v.isEmpty() ? k : v);
                }
            } catch (Exception e) {
                System.err.println("[FzClient] Could not read the romaji dictionary: " + e);
            }
        }
        if (skipped > 0) System.err.println("[FzClient] romaji dictionary: skipped " + skipped + " lines");
        MAP = Collections.unmodifiableMap(m);
        loadedMtime = f.exists() ? f.lastModified() : 0;
        loaded = true;
        lastCheck = System.currentTimeMillis();
        Romaji.clearCache();   // kanji results made with the old words
    }

    private static synchronized void save(Map<String, String> m) {
        MAP = Collections.unmodifiableMap(m);
        File f = file();
        try {
            f.getParentFile().mkdirs();
            File tmp = new File(f.getPath() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp.toPath(), StandardCharsets.UTF_8)) {
                w.write("# FzClient romaji dictionary / ローマ字変換の辞書 (UTF-8)\n");
                w.write("# typed = output      例: kusa = 草 / fzk = ふづき\n");
                w.write("# typed = typed       変換しない (never convert)  例: sore = sore\n");
                w.write("# /jdict add・keep・remove で書き直すと、この3行以外のコメントは消えます\n");
                for (Map.Entry<String, String> e : m.entrySet()) w.write(e.getKey() + " = " + e.getValue() + "\n");
            }
            Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            System.err.println("[FzClient] Could not save the romaji dictionary: " + e);
        }
        loadedMtime = f.exists() ? f.lastModified() : 0;
        loaded = true;
        lastCheck = System.currentTimeMillis();
        Romaji.clearCache();
    }

    private static synchronized Map<String, String> copy() {
        if (!loaded) load();
        return new LinkedHashMap<>(MAP);
    }

    static synchronized List<String> keys() {
        return new ArrayList<>(copy().keySet());
    }

    /** DevTest: empties the dictionary (the test game's own config). */
    public static synchronized void devClear() { save(new LinkedHashMap<>()); }

    /** DevTest: the raw entry for a word (ignores the on/off switch), or null. */
    public static String devGet(String key) {
        maybeReload();
        return MAP.get(key.toLowerCase(Locale.ROOT));
    }

    private static void say(String text) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText("§8[§bFzClient§8]§r " + text));
    }

    // ------------------------------------------------------------------ /jdict

    public static final class Command extends CommandBase {
        @Override public String getCommandName() { return "jdict"; }

        @Override public List<String> getCommandAliases() { return Arrays.asList("romajidict", "fzdict"); }

        @Override public String getCommandUsage(ICommandSender sender) { return "/jdict <add|keep|remove|list|open|reload|test>"; }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
            if (args.length == 1) return getListOfStringsMatchingLastWord(args, "add", "keep", "remove", "list", "open", "reload", "test");
            if (args.length == 2) {
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (sub.equals("remove") || sub.equals("rm") || sub.equals("del") || sub.equals("add") || sub.equals("keep")) {
                    return getListOfStringsMatchingLastWord(args, keys().toArray(new String[0]));
                }
            }
            return null;
        }

        private static void usage() {
            String typed = Lang.t("打つ字"), out = Lang.t("変換後");
            say("§7/jdict add <" + typed + "> <" + out + ">  §8|  §7/jdict keep <" + typed + ">  §8|  §7/jdict remove <" + typed
                    + ">  §8|  §7/jdict list  §8|  §7/jdict open");
        }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
            if ((sub.equals("add") && args.length >= 3) || (sub.equals("keep") && args.length >= 2)) {
                String key = args[1].toLowerCase(Locale.ROOT);
                if (!validKey(key)) {
                    say("§c" + Lang.t("打つ字は英数字だけ（スペースなし）") + ": " + args[1]);
                    return;
                }
                String out = sub.equals("keep") ? key
                        : String.join(" ", Arrays.copyOfRange(args, 2, args.length)).trim();
                if (out.isEmpty() || out.equalsIgnoreCase(key)) out = key;
                if (!validOutput(out)) {
                    say("§c" + Lang.t("変換後の文字が長すぎます"));
                    return;
                }
                synchronized (RomajiDict.class) {
                    Map<String, String> m = copy();
                    if (m.size() >= MAX_ENTRIES && !m.containsKey(key)) {
                        say("§c" + Lang.t("辞書がいっぱいです") + " (" + MAX_ENTRIES + ")");
                        return;
                    }
                    m.put(key, out);
                    save(m);
                }
                if (out.equals(key)) say("§a" + Lang.t("変換しない言葉に追加しました") + ": §f" + key);
                else say("§a" + Lang.t("辞書に追加しました") + ": §f" + key + " §7→ §f" + out);
            } else if ((sub.equals("remove") || sub.equals("rm") || sub.equals("del")) && args.length >= 2) {
                String key = args[1].toLowerCase(Locale.ROOT);
                String was;
                synchronized (RomajiDict.class) {
                    Map<String, String> m = copy();
                    was = m.remove(key);
                    if (was != null) save(m);
                }
                say(was == null ? "§c" + Lang.t("辞書にありません") + ": " + args[1] : "§e" + Lang.t("辞書から外しました") + ": §f" + key);
            } else if (sub.equals("list")) {
                Map<String, String> m = copy();
                if (m.isEmpty()) {
                    say("§7" + Lang.t("辞書は空です") + "  §8(/jdict add kusa 草)");
                    return;
                }
                List<String> items = new ArrayList<>();
                for (Map.Entry<String, String> e : m.entrySet()) {
                    items.add(e.getValue().equals(e.getKey()) ? "§f" + e.getKey() + " §8(" + Lang.t("変換しない") + ")"
                            : "§f" + e.getKey() + " §7→ §f" + e.getValue());
                }
                say("§7" + Lang.t("ローマ字の辞書") + " (" + m.size() + "): " + String.join("§7, ", items));
            } else if (sub.equals("open")) {
                if (!file().exists()) save(copy());
                // Notepad (a .txt file): the IME works there, and saved changes are picked up within a second
                dev.fzkc.fzhud.util.Os.openFile(file());
                say("§a" + Lang.t("辞書のファイルを開きました") + " §8(" + file().getName() + ")");
            } else if (sub.equals("reload")) {
                load();
                say("§a" + Lang.t("辞書を読み込み直しました") + " §8(" + MAP.size() + ")");
            } else if (sub.equals("test") && args.length >= 2) {
                String text = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                String k = Romaji.kana(text);   // hiragana and dictionary words, no Google
                say(k == null ? "§7" + Lang.t("変換しない") : "§7→ §f" + k);
            } else {
                usage();
            }
        }
    }
}
