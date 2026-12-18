package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The "Hypixel" module: tidy looks for the waiting lobby's lines.
 * <pre>
 *   Name has joined (5/16)!                          ->  + (05/16) Name
 *   Name has quit!                                   ->  - Name
 *   The game starts in 5 seconds!                    ->  * The game starts in 5 seconds!   (colours)
 *   You will respawn in 5 seconds!                   ->  * You will respawn in 5 seconds!  (colours)
 *   We don't have enough players! Start cancelled.   ->  * Start cancelled.
 * </pre>
 * Nothing but the chat box sees the new look: {@link #shown} runs when the line is put into the chat's own list
 * (MixinGuiNewChat), after every chat listener, the chat log file and the game's "[CHAT]" log got the server's text.
 * The whole line has to match, so a player's line ("Name: The game starts in 5 seconds!") never does.
 * <p>
 * A countdown can stay on one line: the chat box then takes the line before it away (FzChat, {@link #take}).
 */
public final class HypixelLines {

    /** What our own chat features put around a line: the time in front, "(x2)" behind. */
    private static final String TIME = "^((?:\\[\\d{1,2}:\\d{2}(?::\\d{2})?\\] )?)", END = "((?: \\(x\\d+\\))?)\\s*$";
    /** The name as it is: a nick, a hidden (§k) name, with a rank if there is one. */
    private static final String NAME = "((?:\\[[^\\]\\s]{1,12}\\] )?[^\\s:]{1,40})";
    private static final Pattern JOIN = Pattern.compile(TIME + NAME + " has joined \\((\\d{1,3})/(\\d{1,3})\\)!" + END);
    private static final Pattern QUIT = Pattern.compile(TIME + NAME + " has quit!" + END);
    private static final Pattern COUNT = Pattern.compile(TIME + "(The game starts in|You will respawn in) (\\d{1,3}) (seconds?|minutes?)!" + END);
    private static final Pattern CANCEL = Pattern.compile(TIME + "We don't have enough players! Start cancell?ed\\." + END);

    private static final String CODES = "0123456789abcdefklmnorABCDEFKLMNOR";

    private HypixelLines() { }

    // ------------------------------------------------------------------ one line for a countdown

    /** Lines of the same kind can take each other's place. */
    private static final int START = 1, RESPAWN = 2, PLAYERS = 3;
    /** A step of a countdown may come this much later than its number says. */
    private static final long LATE_MS = 5000;

    /** The line being added now (null: an ordinary one) and whether it takes the last one's place. */
    public static final class Shown {
        public final IChatComponent line;
        /** The line that goes away, or null. */
        public final IChatComponent replaces;

        Shown(IChatComponent line, IChatComponent replaces) {
            this.line = line;
            this.replaces = replaces;
        }
    }

    private static Shown current;
    /** The last line of each kind, its number (seconds) and time. */
    private static final IChatComponent[] lastLine = new IChatComponent[4];
    private static final int[] lastLeft = new int[4];
    private static final long[] lastAt = new long[4];
    private static Object world;

    /** Called by the chat box after a line was added: what is special about it. */
    public static Shown take() {
        Shown s = current;
        current = null;
        return s;
    }

    private static void note(int kind, int left, IChatComponent line, boolean fold) {
        Object w = Minecraft.getMinecraft().theWorld;
        if (w != world) {   // another lobby or game: its lines are not a continuation
            world = w;
            java.util.Arrays.fill(lastLine, null);
        }
        long now = System.currentTimeMillis();
        IChatComponent old = lastLine[kind];
        // a countdown goes on only when the number went down in about that time; starting over gets its own line
        boolean same = old != null && (kind == PLAYERS
                || left <= lastLeft[kind] && now - lastAt[kind] <= (lastLeft[kind] - left) * 1000L + LATE_MS);
        lastLine[kind] = line;
        lastLeft[kind] = left;
        lastAt[kind] = now;
        current = new Shown(line, fold && same ? old : null);
    }

    // ------------------------------------------------------------------ the new look

    /** These lines are ours: the translator leaves them alone. */
    public static boolean styles(String plain) {
        if (plain == null || !maybe(plain) || !HypixelCleanup.on()) return false;
        return Modules.hypLineJoins.get() && (JOIN.matcher(plain).matches() || QUIT.matcher(plain).matches())
                || Modules.hypLineCount.get() && (COUNT.matcher(plain).matches() || CANCEL.matcher(plain).matches());
    }

    private static boolean maybe(String s) {
        return s.length() <= 160 && (s.contains(" has joined (") || s.contains(" has quit!") || s.contains("The game starts in ")
                || s.contains("You will respawn in ") || s.contains("We don't have enough players!"));
    }

    /** The line as it goes into the chat box: the tidy one, or the same object when it is none of ours. */
    public static IChatComponent shown(IChatComponent line) {
        current = null;
        try {
            if (line == null || !Modules.hypixel.enabled || !maybe(line.getUnformattedText().replaceAll("§.", ""))) return line;
            if (!HypixelCleanup.on()) return line;
            IChatComponent out = restyle(line);
            if (out == null) return line;
            Extras.shownAs(line, out);   // "(x2)" stacking looks for the line that is really in the chat
            return out;
        } catch (Throwable t) {
            current = null;
            return line;
        }
    }

    private static IChatComponent restyle(IChatComponent line) {
        Line l = new Line(line);
        String s = l.plain;
        boolean joins = Modules.hypLineJoins.get(), count = Modules.hypLineCount.get();
        boolean foldJoins = Modules.hypFoldJoins.get(), foldCount = Modules.hypFoldCount.get();

        Matcher m = JOIN.matcher(s);
        if (m.matches()) {
            IChatComponent out = !joins ? line : l.with(m, 1, "§a§l+ §e(§b" + pad(m.group(3), m.group(4)) + "§e/§b" + m.group(4) + "§e) ", 2, 5);
            note(PLAYERS, 0, out, foldJoins);
            return out;
        }
        m = QUIT.matcher(s);
        if (m.matches()) {
            IChatComponent out = !joins ? line : l.with(m, 1, "§c§l- ", 2, 3);
            note(PLAYERS, 0, out, foldJoins);
            return out;
        }
        m = COUNT.matcher(s);
        if (m.matches()) {
            IChatComponent out = !count ? line : l.with(m, 1, "§e§l* §a" + m.group(2) + " §b§l" + m.group(3) + " §a" + m.group(4) + "!", 0, 5);
            int left = Integer.parseInt(m.group(3)) * (m.group(4).startsWith("minute") ? 60 : 1);
            note(m.group(2).startsWith("The") ? START : RESPAWN, left, out, foldCount);
            return out;
        }
        m = CANCEL.matcher(s);
        if (m.matches()) {
            lastLine[START] = null;   // the next countdown starts over
            return !count ? line : l.with(m, 1, "§e§l* §cStart cancelled.", 0, 2);
        }
        return null;
    }

    private static String pad(String n, String max) {
        if (!Modules.hypLinePad.get()) return n;
        StringBuilder sb = new StringBuilder(n);
        while (sb.length() < max.length()) sb.insert(0, '0');
        return sb.toString();
    }

    /** A chat line as text without colour codes, and where each letter came from. */
    private static final class Line {
        private final List<String> texts = new ArrayList<String>();
        private final List<ChatStyle> styles = new ArrayList<ChatStyle>();
        final String plain;

        Line(IChatComponent line) {
            StringBuilder sb = new StringBuilder();
            for (IChatComponent c : line) {   // every piece, with the style it ends up with
                String t = c.getUnformattedTextForChat();
                if (t == null || t.isEmpty()) continue;
                texts.add(t);
                styles.add(c.getChatStyle());
                for (int i = 0; i < t.length(); i++) {
                    if (code(t, i)) i++;
                    else sb.append(t.charAt(i));
                }
            }
            plain = sb.toString();
        }

        private static boolean code(String t, int i) {
            return t.charAt(i) == '§' && i + 1 < t.length() && CODES.indexOf(t.charAt(i + 1)) >= 0;
        }

        /** [group a as it is] text [group b as it is, 0 = none] [group c as it is]. */
        IChatComponent with(Matcher m, int a, String text, int b, int c) {
            IChatComponent out = new ChatComponentText("");
            copy(out, m.start(a), m.end(a));
            out.appendSibling(new ChatComponentText(text));
            if (b > 0) copy(out, m.start(b), m.end(b));
            copy(out, m.start(c), m.end(c));
            return out;
        }

        /** Letters from..to with their own colours, hover and click. */
        private void copy(IChatComponent out, int from, int to) {
            int at = 0;
            for (int p = 0; p < texts.size() && at < to; p++) {
                String t = texts.get(p);
                StringBuilder sb = new StringBuilder();
                String codes = "";   // the colour codes inside this piece that count for the next letter
                boolean fresh = true;
                for (int i = 0; i < t.length(); i++) {
                    if (code(t, i)) {
                        char k = Character.toLowerCase(t.charAt(i + 1));
                        String one = t.substring(i, i + 2);
                        codes = k >= 'k' && k <= 'o' ? codes + one : one;   // a colour (or reset) ends bold and the like
                        fresh = true;
                        i++;
                        continue;
                    }
                    if (at >= from && at < to) {
                        if (fresh) sb.append(codes);
                        fresh = false;
                        sb.append(t.charAt(i));
                    }
                    at++;
                }
                if (sb.length() == 0) continue;
                ChatComponentText piece = new ChatComponentText(sb.toString());
                piece.setChatStyle(styles.get(p).createDeepCopy());
                out.appendSibling(piece);
            }
        }
    }
}
