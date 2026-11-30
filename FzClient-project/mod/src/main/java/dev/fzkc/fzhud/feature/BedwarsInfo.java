package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.Stats;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.world.World;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the Bed Wars HUDs show, read from the game itself:
 * <ul>
 * <li>Generators: Hypixel floats names above the diamond and emerald generators ("Tier II", "Diamond",
 *     "Spawns in 23 seconds") on invisible armor stands, and puts a spinning diamond / emerald block on the head of
 *     another one. The sidebar has the time to the next tier ("Diamond II in 4:59").</li>
 * <li>Team upgrades and traps: the chat line your team gets when someone buys one ("Name purchased Sharpened
 *     Swords", "Name purchased Alarm Trap"), and the trap going off (the "TRAP TRIGGERED!" title, or a chat line with
 *     "set off").</li>
 * </ul>
 * Everything starts over in a new world and when a game starts.
 */
public final class BedwarsInfo {
    public static final int DIAMOND = 0, EMERALD = 1;

    // ------------------------------------------------------------------ Bed Wars or not

    /**
     * In a Bed Wars game (not its lobby). On Hypixel by where the server says you are (the same check as the void
     * alerts); while that is not known yet, and on other servers, by the sidebar: titled BED WARS and showing a
     * generator / bed line, which lobbies don't have. The waiting room before the game counts as the game on
     * Hypixel (same map, same mode), so there it also takes the start line or that sidebar.
     */
    public static boolean inGame() {
        if (Stats.onHypixel() && Stats.current != null) {
            return Stats.current == Game.BEDWARS && !Stats.lobby && (started || sidebarGame);
        }
        return sidebarGame;
    }

    /** The game-start line came in this world. */
    private static boolean started;

    /** The two Bed Wars HUDs (set by them), so nothing is read while both are off. */
    public static dev.fzkc.fzhud.hud.HudElement genHud, teamHud;

    private static boolean wanted(dev.fzkc.fzhud.hud.HudElement e) {
        return e != null && e.enabled;
    }

    // ------------------------------------------------------------------ generators

    /** One kind of generator (diamond or emerald) as last read. */
    public static final class Gen {
        /** Current tier 1..4, 0 = not known. */
        public int tier;
        /** Seconds the floating text said, -1 = never seen; and when it was read. */
        int seconds = -1;
        long readAt;
        /** Longest countdown seen at this tier: the time between two spawns (to go on counting while out of range). */
        int period;
        /** The next tier (from the sidebar) and when it comes, 0 = not shown. */
        public int nextTier;
        long nextTierAt;

        /** Seconds to the next spawn, -1 when not known. Keeps counting down (and round) while out of range. */
        public int secondsLeft() {
            if (seconds < 0) return -1;
            long gone = (System.currentTimeMillis() - readAt) / 1000L;
            long left = seconds - gone;
            if (left >= 0) return (int) left;
            if (period <= 0) return -1;
            return (int) (((left % (period + 1)) + period + 1) % (period + 1));
        }

        /** Seconds to the next tier, -1 when not shown. */
        public int nextTierSeconds() {
            if (nextTier <= 0) return -1;
            long left = (nextTierAt - System.currentTimeMillis() + 999) / 1000L;
            return left < 0 ? -1 : (int) left;
        }

        /** Anything to show at all. */
        public boolean known() {
            return tier > 0 || secondsLeft() >= 0 || nextTierSeconds() >= 0;
        }

        void clear() {
            tier = 0;
            seconds = -1;
            period = 0;
            nextTier = 0;
        }
    }

    public static final Gen[] GENS = {new Gen(), new Gen()};

    private static final Pattern SPAWNS = Pattern.compile("Spawns? in (\\d+) seconds?", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIER = Pattern.compile("^Tier ([IV]+)$", Pattern.CASE_INSENSITIVE);
    /** Sidebar: "Diamond II in 4:59" / "Emerald III in 10:02". */
    private static final Pattern NEXT_TIER = Pattern.compile("(Diamond|Emerald) ([IV]+) in (\\d{1,3}):(\\d\\d)", Pattern.CASE_INSENSITIVE);
    /** Everything but printable ASCII. */
    private static final Pattern JUNK = Pattern.compile("[^\\x20-\\x7E]");

    public static int roman(String s) {
        switch (s.toUpperCase(Locale.ROOT)) {
            case "I": return 1;
            case "II": return 2;
            case "III": return 3;
            case "IV": return 4;
            case "V": return 5;
            default: return 0;
        }
    }

    public static String roman(int n) {
        switch (n) {
            case 1: return "I";
            case 2: return "II";
            case 3: return "III";
            case 4: return "IV";
            case 5: return "V";
            default: return "";
        }
    }

    /** A floating text: where it is and what it says (without colours). */
    private static final class Text {
        final double x, y, z;
        final String plain;

        Text(double x, double y, double z, String plain) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.plain = plain;
        }
    }

    /** A spot known to be a diamond / emerald generator (its name, or the block on a stand's head). */
    private static final class Mark {
        final double x, y, z;
        final int kind;

        Mark(double x, double y, double z, int kind) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.kind = kind;
        }
    }

    private static final List<Text> texts = new ArrayList<>();
    private static final List<Mark> marks = new ArrayList<>();
    private static boolean sidebarGame;

    private static int kindOf(ItemStack s) {
        if (s == null) return -1;
        Block b = Block.getBlockFromItem(s.getItem());
        if (b == Blocks.diamond_block) return DIAMOND;
        if (b == Blocks.emerald_block) return EMERALD;
        return -1;
    }

    /** The generator a floating text belongs to: a name / block above the same spot, else the block below it. */
    private static int kindAt(World w, Text t) {
        Mark best = null;
        double bestD = 2.25;
        for (Mark m : marks) {
            double dx = m.x - t.x, dz = m.z - t.z;
            double d = dx * dx + dz * dz;
            if (d < bestD && Math.abs(m.y - t.y) < 6) {
                bestD = d;
                best = m;
            }
        }
        if (best != null) return best.kind;
        BlockPos p = new BlockPos(t.x, t.y, t.z);
        for (int i = 0; i < 8; i++) {
            Block b = w.getBlockState(p.down(i)).getBlock();
            if (b == Blocks.diamond_block) return DIAMOND;
            if (b == Blocks.emerald_block) return EMERALD;
        }
        return -1;
    }

    private static void scanGenerators(Minecraft mc) {
        texts.clear();
        marks.clear();
        for (Entity e : mc.theWorld.loadedEntityList) {
            if (!(e instanceof EntityArmorStand)) continue;
            EntityArmorStand s = (EntityArmorStand) e;
            int kind = kindOf(s.getEquipmentInSlot(4));
            if (kind < 0) kind = kindOf(s.getHeldItem());
            if (kind >= 0) marks.add(new Mark(s.posX, s.posY, s.posZ, kind));
            if (!s.hasCustomName()) continue;
            String plain = EnumChatFormatting.getTextWithoutFormattingCodes(s.getCustomNameTag());
            if (plain == null) continue;
            plain = plain.trim();
            String low = plain.toLowerCase(Locale.ROOT);
            if (low.equals("diamond") || low.equals("diamonds")) marks.add(new Mark(s.posX, s.posY, s.posZ, DIAMOND));
            else if (low.equals("emerald") || low.equals("emeralds")) marks.add(new Mark(s.posX, s.posY, s.posZ, EMERALD));
            else if (low.startsWith("tier ") || low.startsWith("spawn")) texts.add(new Text(s.posX, s.posY, s.posZ, plain));
        }
        // the nearest generator of each kind counts (you are usually waiting at that one)
        double[] spawnD = {Double.MAX_VALUE, Double.MAX_VALUE}, tierD = {Double.MAX_VALUE, Double.MAX_VALUE};
        int[] spawn = {-1, -1}, tier = {0, 0};
        for (Text t : texts) {
            int kind = kindAt(mc.theWorld, t);
            if (kind < 0) continue;
            double d = mc.thePlayer.getDistanceSq(t.x, t.y, t.z);
            Matcher m = SPAWNS.matcher(t.plain);
            if (m.find()) {
                if (d < spawnD[kind]) {
                    spawnD[kind] = d;
                    try {
                        spawn[kind] = Integer.parseInt(m.group(1));
                    } catch (NumberFormatException ignored) {
                        // a number too long: leave it
                    }
                }
                continue;
            }
            m = TIER.matcher(t.plain);
            if (m.find() && d < tierD[kind]) {
                tierD[kind] = d;
                tier[kind] = roman(m.group(1));
            }
        }
        long now = System.currentTimeMillis();
        for (int k = 0; k < 2; k++) {
            Gen g = GENS[k];
            // the sidebar is ahead for a moment when a tier comes: never show the tier it says is still to come
            if (tier[k] > 0 && tier[k] != g.tier && (g.nextTier <= 0 || tier[k] < g.nextTier)) {
                g.tier = tier[k];
                g.period = 0;   // a new tier spawns faster
            }
            if (spawn[k] >= 0) {
                g.seconds = spawn[k];
                g.readAt = now;
                if (spawn[k] > g.period && spawn[k] < 600) g.period = spawn[k];
            }
        }
    }

    /** Sidebar lines (colours kept), top to bottom; empty without a sidebar. */
    private static List<String> sidebar(Minecraft mc, String[] title) {
        List<String> out = new ArrayList<>();
        Scoreboard sb = mc.theWorld.getScoreboard();
        ScoreObjective obj = sb.getObjectiveInDisplaySlot(1);
        if (obj == null) return out;
        title[0] = obj.getDisplayName();
        for (Score s : sb.getSortedScores(obj)) {
            String name = s.getPlayerName();
            if (name == null || name.startsWith("#")) continue;
            out.add(0, ScorePlayerTeam.formatPlayerName(sb.getPlayersTeam(name), name));
        }
        return out;
    }

    private static void scanSidebar(Minecraft mc) {
        String[] title = {""};
        List<String> lines = sidebar(mc, title);
        String t = EnumChatFormatting.getTextWithoutFormattingCodes(title[0]);
        boolean bedwarsTitle = t != null && t.toUpperCase(Locale.ROOT).replace(" ", "").contains("BEDWARS");
        boolean gameLine = false;
        boolean[] seen = new boolean[2];
        long now = System.currentTimeMillis();
        for (String line : lines) {
            String plain = EnumChatFormatting.getTextWithoutFormattingCodes(line);
            if (plain == null) continue;
            // Hypixel puts emoji and other odd characters in sidebar lines (to keep them apart), sometimes in the
            // middle of a word: only plain ASCII is kept for reading
            plain = JUNK.matcher(plain).replaceAll("");
            String low = plain.toLowerCase(Locale.ROOT);
            if (low.contains("bed destruction") || low.contains("sudden death") || low.contains("game end")) gameLine = true;
            Matcher m = NEXT_TIER.matcher(plain);
            if (!m.find()) continue;
            gameLine = true;
            int kind = m.group(1).equalsIgnoreCase("diamond") ? DIAMOND : EMERALD;
            int next = roman(m.group(2));
            int secs = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
            Gen g = GENS[kind];
            g.nextTier = next;
            // the sidebar only shows whole seconds: keep the old end time while it still fits, so it doesn't jump
            long at = now + secs * 1000L;
            if (Math.abs(at - g.nextTierAt) > 1500) g.nextTierAt = at;
            if (g.tier == 0 && next > 1) g.tier = next - 1;
            if (g.tier >= next) g.tier = next - 1;   // the stands still said the old tier... the sidebar is newer
            seen[kind] = true;
        }
        for (int k = 0; k < 2; k++) {
            if (seen[k]) continue;
            Gen g = GENS[k];
            // the line is gone: that tier came (the floating text will say so too)
            if (g.nextTier > 0 && g.tier < g.nextTier && g.nextTierSeconds() <= 1) g.tier = g.nextTier;
            g.nextTier = 0;
        }
        sidebarGame = bedwarsTitle && gameLine;
    }

    // ------------------------------------------------------------------ team upgrades and traps

    /** Team upgrades: [what] = level (0 = not bought). */
    public static final int SHARP = 0, PROT = 1, HASTE = 2, FORGE = 3, HEAL = 4, DRAGON = 5, FEATHER = 6, UPGRADES = 7;
    public static final int[] upgrades = new int[UPGRADES];
    /** Highest level of each upgrade. */
    public static final int[] MAX = {1, 4, 2, 4, 1, 1, 2};
    /** Hypixel's names (the shop and the chat say them like this). */
    public static final String[] UPGRADE_NAMES = {"Sharpened Swords", "Reinforced Armor", "Maniac Miner", "Forge", "Heal Pool", "Dragon Buff", "Cushioned Boots"};
    private static final String[] FORGES = {"Iron Forge", "Golden Forge", "Emerald Forge", "Molten Forge"};

    public static final String[] TRAPS = {"It's a trap!", "Counter-Offensive Trap", "Alarm Trap", "Miner Fatigue Trap"};
    /** Queued traps (index into TRAPS), the next one to go off first. */
    public static final List<Integer> traps = new ArrayList<>();
    /** When something last changed (the HUD shows it lit up for a moment). */
    public static long changedAt;

    /** "Name purchased Sharpened Swords" (a rank in front is allowed). */
    private static final Pattern PURCHASE = Pattern.compile("^(?:\\[[^\\]]{1,24}\\] )?([A-Za-z0-9_]{1,16}) purchased (.+?)\\s*$");

    /** The name of a forge level ("Golden Forge"), or the plain name with the level. */
    public static String upgradeName(int what, int level) {
        if (what == FORGE && level >= 1 && level <= 4) return FORGES[level - 1];
        if (MAX[what] <= 1) return UPGRADE_NAMES[what];
        return UPGRADE_NAMES[what] + " " + roman(level);
    }

    /** The last team upgrade / trap bought (lower case), whether it came as "You purchased", and when. */
    private static String lastBought;
    private static boolean lastBoughtByYou;
    private static long lastBoughtAt;

    /** A trap or team upgrade name (lower case), not a shop item. */
    private static boolean isTeamItem(String low) {
        for (String t : TRAPS) if (low.equals(t.toLowerCase(Locale.ROOT))) return true;
        for (String f : FORGES) if (low.equals(f.toLowerCase(Locale.ROOT))) return true;
        for (String u : UPGRADE_NAMES) if (low.startsWith(u.toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    /** Returns true when the line was a team upgrade or trap purchase. */
    public static boolean purchase(String plain) {
        Matcher m = PURCHASE.matcher(plain);
        if (!m.matches()) return false;
        String item = m.group(2);
        if (item.endsWith(".")) item = item.substring(0, item.length() - 1);
        String low = item.toLowerCase(Locale.ROOT);
        // the buyer may get "You purchased X" as well as the team's "Name purchased X": the same thing from the
        // other kind of line right after counts once (else one trap would be queued twice)
        boolean you = m.group(1).equals("You");
        long now = System.currentTimeMillis();
        boolean echo = low.equals(lastBought) && you != lastBoughtByYou && now - lastBoughtAt < 1500;
        if (isTeamItem(low)) {
            lastBought = low;
            lastBoughtByYou = you;
            lastBoughtAt = now;
            if (echo) return true;
        }
        for (int i = 0; i < TRAPS.length; i++) {
            if (low.equals(TRAPS[i].toLowerCase(Locale.ROOT))) {
                traps.add(i);
                // the queue holds 3 at most: a 4th means one went off without us seeing it (the oldest goes first)
                while (traps.size() > 3) traps.remove(0);
                changedAt = System.currentTimeMillis();
                return true;
            }
        }
        for (int i = 0; i < FORGES.length; i++) {
            if (low.equals(FORGES[i].toLowerCase(Locale.ROOT))) {
                upgrades[FORGE] = Math.max(upgrades[FORGE], i + 1);
                changedAt = System.currentTimeMillis();
                return true;
            }
        }
        for (int u = 0; u < UPGRADES; u++) {
            String base = UPGRADE_NAMES[u].toLowerCase(Locale.ROOT);
            if (!low.startsWith(base)) continue;
            String rest = item.substring(base.length()).trim();
            int level = rest.isEmpty() ? upgrades[u] + 1 : roman(rest);
            if (level <= 0) return false;
            upgrades[u] = Math.min(MAX[u], Math.max(upgrades[u], level));
            changedAt = System.currentTimeMillis();
            return true;
        }
        return false;
    }

    private static long trapGoneAt;

    /** A trap went off: the one it names, else the first in the queue. Two signals for the same trap count once. */
    public static void trapTriggered(String text) {
        long now = System.currentTimeMillis();
        if (now - trapGoneAt < 2500 || traps.isEmpty()) return;
        trapGoneAt = now;
        int at = 0;
        if (text != null) {
            String low = text.toLowerCase(Locale.ROOT);
            for (int i = 0; i < traps.size(); i++) {
                String name = TRAPS[traps.get(i)].toLowerCase(Locale.ROOT);
                String shortName = name.endsWith(" trap") ? name.substring(0, name.length() - 5) : name;
                if (low.contains(name) || low.contains(shortName)) {
                    at = i;
                    break;
                }
            }
        }
        traps.remove(at);
        changedAt = now;
    }

    public static void resetTeam() {
        java.util.Arrays.fill(upgrades, 0);
        traps.clear();
        changedAt = 0;
        lastBought = null;
    }

    public static boolean anyTeamInfo() {
        if (!traps.isEmpty()) return true;
        for (int u : upgrades) if (u > 0) return true;
        return false;
    }

    // ------------------------------------------------------------------ events

    private World lastWorld;
    private int ticks;
    private String lastTitle = "";
    private int lastTitleTimer;

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != lastWorld) {
            lastWorld = mc.theWorld;
            for (Gen g : GENS) g.clear();
            resetTeam();
            sidebarGame = false;
            started = false;
            lastTitle = "";
        }
        if (mc.theWorld == null || mc.thePlayer == null) return;
        if (++ticks % 10 != 0) return;
        if (!wanted(genHud) && !wanted(teamHud)) return;   // both HUDs off: nothing to read
        try {
            scanSidebar(mc);
            if (wanted(genHud) && inGame()) scanGenerators(mc);
            title(mc);
        } catch (RuntimeException e) {
            // a half-updated scoreboard or entity list: next time
        }
    }

    /** The "TRAP TRIGGERED!" title. */
    private void title(Minecraft mc) {
        String t;
        int timer;
        try {
            t = net.minecraftforge.fml.relauncher.ReflectionHelper.getPrivateValue(
                    net.minecraft.client.gui.GuiIngame.class, mc.ingameGUI, "field_175201_x");
            Integer left = net.minecraftforge.fml.relauncher.ReflectionHelper.getPrivateValue(
                    net.minecraft.client.gui.GuiIngame.class, mc.ingameGUI, "field_175195_w");
            timer = left == null ? 0 : left;
        } catch (Throwable e) {
            return;
        }
        if (t == null) t = "";
        // the text stays after the title is gone: a new title is a new text, or the same one shown again
        // (its timer starts over, so it is longer than at the last look)
        boolean fresh = !t.equals(lastTitle) || timer > lastTitleTimer;
        lastTitle = t;
        lastTitleTimer = timer;
        if (!fresh || timer <= 0) return;
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(t);
        if (plain != null && plain.toUpperCase(Locale.ROOT).contains("TRAP TRIGGERED")) {
            String sub = null;
            try {
                sub = net.minecraftforge.fml.relauncher.ReflectionHelper.getPrivateValue(
                        net.minecraft.client.gui.GuiIngame.class, mc.ingameGUI, "field_175200_y");
            } catch (Throwable ignored) {
                // just the first trap then
            }
            trapTriggered(sub == null ? null : EnumChatFormatting.getTextWithoutFormattingCodes(sub));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onChat(ClientChatReceivedEvent event) {
        if (event.type == 2 || event.message == null) return;
        String plain = EnumChatFormatting.getTextWithoutFormattingCodes(event.message.getUnformattedText());
        if (plain == null) return;
        plain = plain.trim();
        if (plain.startsWith("Protect your bed and destroy the enemy beds")) {
            resetTeam();
            started = true;
            return;
        }
        if (plain.indexOf(':') >= 0) return;   // someone talking
        if (purchase(plain)) return;
        String low = plain.toLowerCase(Locale.ROOT);
        if ((low.contains("trap") || low.contains("it's a trap")) && (low.contains("set off") || low.contains("triggered"))) {
            trapTriggered(plain);
        }
    }
}
