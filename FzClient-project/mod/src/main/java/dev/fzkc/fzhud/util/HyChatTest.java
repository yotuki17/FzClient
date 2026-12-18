package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.chat.FzChat;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.feature.HypixelCleanup;
import dev.fzkc.fzhud.gui.SettingsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.network.play.server.S45PacketTitle;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * -Dfzclient.uitest=hychat: the Hypixel module's chat lines. Lines shaped like Hypixel's (pieces with colours, and old
 * colour codes) go through the real packet handler; the chat box, the events and the titles are checked (PASS/FAIL in
 * the log), then pictures are saved (screenshots/hychat_*.png).
 */
final class HyChatTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String EXTRA = "{\"text\":\"\",\"extra\":[";
    private static int pass, fail;
    private static final Map<Setting, JsonElement> saved = new IdentityHashMap<Setting, JsonElement>();
    private static final List<String> events = new ArrayList<String>();
    private static boolean chatBefore, hypBefore;
    private static int langBefore;

    /** The last listener of the chat event: what every feature and mod gets to read. */
    public static final class Probe {
        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onChat(ClientChatReceivedEvent e) {
            if (!e.isCanceled() && e.type != 2) events.add(EnumChatFormatting.getTextWithoutFormattingCodes(e.message.getUnformattedText()));
        }
    }

    static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("hychat FAIL (exception)", t);
            fail++;
            if (w < 400) mc.shutdown();
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        if (w == 30) {
            for (Setting s : Modules.chat.settings) saved.put(s, s.save());
            for (Setting s : Modules.hypixel.settings) saved.put(s, s.save());
            chatBefore = Modules.chat.enabled;
            hypBefore = Modules.hypixel.enabled;
            langBefore = Modules.langChoice.index;
            for (Setting s : Modules.chat.settings) s.reset();
            for (Setting s : Modules.hypixel.settings) s.reset();
            Modules.chat.enabled = Modules.hypixel.enabled = true;
            HypixelCleanup.devOn = true;
            MinecraftForge.EVENT_BUS.register(new Probe());
        }
        if (w == 35) looks(mc);
        if (w == 40) others(mc);
        if (w == 45) folds(mc, true);
        if (w == 50) { Modules.chatCustom.value = false; folds(mc, false); }
        if (w == 55) { Modules.chatCustom.value = true; titles(mc); }
        if (w == 60) titlesFromNetwork(mc);
        if (w == 65) check("title from the network thread hidden", !titleText(mc).contains("AFK"), titleText(mc));

        // scrolled up (the chat is open): custom chat, its party tab, the vanilla look
        if (w == 70) { clear(mc); filler(mc, 60); mc.displayGuiScreen(new GuiChat()); }
        if (w == 72) scrolled(mc, "custom", 10);
        if (w == 73) scrolled(mc, "custom, 1 up", 1);
        if (w == 74) scrolled(mc, "custom, top", 1000);
        if (w == 75) FzChat.tab = FzChat.PARTY;
        if (w == 78) scrolled(mc, "party tab", 5);
        if (w == 79) { FzChat.tab = FzChat.ALL; Modules.chatCustom.value = false; }
        if (w == 82) scrolled(mc, "vanilla look", 10);
        if (w == 83) scrolled(mc, "vanilla look, top", 1000);
        if (w == 84) { Modules.chatCustom.value = true; mc.displayGuiScreen(null); speed(mc); }

        // pictures
        if (w == 90) { clear(mc); mc.displayGuiScreen(null); scene(mc); }
        if (w == 110) { shot(mc, "hychat_custom"); mc.displayGuiScreen(new GuiChat()); }
        if (w == 120) { shot(mc, "hychat_custom_open"); mc.displayGuiScreen(null); Modules.chatCustom.value = false; }
        if (w == 130) { clear(mc); Modules.chatTimestamps.value = true; scene(mc); }
        if (w == 150) { shot(mc, "hychat_vanilla_time"); Modules.chatTimestamps.value = false; Modules.chatCustom.value = true; }
        if (w == 151) {
            clear(mc);
            Modules.hypixel.enabled = false;
            scene(mc);
            Modules.hypixel.enabled = true;
        }
        if (w == 170) { shot(mc, "hychat_before"); clear(mc); }
        if (w == 175) mc.displayGuiScreen(SettingsScreen.devOpen("hypixel", null));
        if (w == 175) Modules.langChoice.index = 0;
        if (w == 200) { shot(mc, "hychat_settings_ja"); Modules.langChoice.index = 1; }
        if (w == 225) {
            shot(mc, "hychat_settings_en");
            mc.displayGuiScreen(null);
            for (Map.Entry<Setting, JsonElement> e : saved.entrySet()) if (!e.getValue().isJsonNull()) e.getKey().load(e.getValue());
            Modules.chat.enabled = chatBefore;
            Modules.hypixel.enabled = hypBefore;
            Modules.langChoice.index = langBefore;
            HypixelCleanup.devOn = false;
            LOG.info("hychat result: " + pass + " pass, " + fail + " fail");
            mc.shutdown();
        }
    }

    // ------------------------------------------------------------------ the lines

    private static String piece(String text, String color, String more) {
        return "{\"text\":\"" + text + "\"" + (color == null ? "" : ",\"color\":\"" + color + "\"") + more + "}";
    }

    private static IChatComponent json(String s) { return IChatComponent.Serializer.jsonToComponent(s); }

    /** The way Hypixel sends it: one piece per colour. */
    private static IChatComponent join(String name, String color, int n, int max) {
        return json(EXTRA + piece(name, color, "") + "," + piece(" has joined (", "yellow", "") + "," + piece("" + n, "aqua", "") + ","
                + piece("/", "yellow", "") + "," + piece("" + max, "aqua", "") + "," + piece(")!", "yellow", "") + "]}");
    }

    private static IChatComponent quit(String name, String color) {
        return json(EXTRA + piece(name, color, "") + "," + piece(" has quit!", "yellow", "") + "]}");
    }

    private static IChatComponent starts(int n) {
        return json(EXTRA + piece("The game starts in ", "yellow", "") + "," + piece("" + n, n > 5 ? "gold" : "red", "") + ","
                + piece(n == 1 ? " second!" : " seconds!", "yellow", "") + "]}");
    }

    private static IChatComponent respawn(int n) {
        return text("§eYou will respawn in §c" + n + " §esecond" + (n == 1 ? "" : "s") + "!");
    }

    private static IChatComponent text(String s) { return new ChatComponentText(s); }

    private static void feed(Minecraft mc, IChatComponent c) { mc.getNetHandler().handleChat(new S02PacketChat(c, (byte) 0)); }

    // ------------------------------------------------------------------ checks

    private static void check(String what, boolean ok, Object got) {
        if (ok) pass++; else fail++;
        LOG.info("hychat " + (ok ? "PASS" : "FAIL") + " [" + what + "] " + got);
    }

    private static Object field(Class<?> c, Object o, String... names) throws Exception {
        for (String n : names) {
            try {
                Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(names[0]);
    }

    private static FzChat chat(Minecraft mc) { return (FzChat) mc.ingameGUI.getChatGUI(); }

    @SuppressWarnings("unchecked")
    private static List<ChatLine> all(Minecraft mc) throws Exception {
        return (List<ChatLine>) field(GuiNewChat.class, chat(mc), "chatLines", "field_146252_h");
    }

    @SuppressWarnings("unchecked")
    private static List<ChatLine> drawn(Minecraft mc) throws Exception {
        return (List<ChatLine>) field(GuiNewChat.class, chat(mc), "drawnChatLines", "field_146253_i");
    }

    private static int scroll(Minecraft mc) throws Exception {
        return (Integer) field(GuiNewChat.class, chat(mc), "scrollPos", "field_146250_j");
    }

    private static void clear(Minecraft mc) { mc.ingameGUI.getChatGUI().clearChatMessages(); }

    private static String plain(IChatComponent c) { return EnumChatFormatting.getTextWithoutFormattingCodes(c.getUnformattedText()); }

    /** Line i (0 = newest) as it is drawn, without the resets between the pieces. */
    private static String look(Minecraft mc, int i) throws Exception {
        return all(mc).size() <= i ? null : all(mc).get(i).getChatComponent().getFormattedText().replace("§r", "");
    }

    private static String texts(Minecraft mc) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = all(mc).size() - 1; i >= 0; i--) sb.append(sb.length() == 0 ? "" : " | ").append(plain(all(mc).get(i).getChatComponent()));
        return sb.toString();
    }

    /** The rows on screen are exactly the messages, in order, and the chat box knows which row belongs to which. */
    private static String damage(Minecraft mc) throws Exception {
        GuiNewChat c = chat(mc);
        int width = MathHelper.floor_float(c.getChatWidth() / c.getChatScale()), at = 0;
        List<ChatLine> drawn = drawn(mc);
        for (ChatLine l : all(mc)) {
            List<IChatComponent> rows = GuiUtilRenderComponents.splitText(l.getChatComponent(), width, mc.fontRendererObj, false, false);
            for (int r = rows.size() - 1; r >= 0; r--, at++) {
                if (at >= drawn.size()) return "row missing for " + plain(l.getChatComponent());
                ChatLine d = drawn.get(at);
                if (!plain(d.getChatComponent()).equals(plain(rows.get(r)))) return "row " + at + " is " + plain(d.getChatComponent());
                if (!chat(mc).messageOf(d).equals(plain(l.getChatComponent()))) return "row " + at + " mapped to " + chat(mc).messageOf(d);
            }
        }
        return at == drawn.size() ? null : (drawn.size() - at) + " rows too many";
    }

    private static void one(Minecraft mc, String what, IChatComponent c, String want) throws Exception {
        clear(mc);
        events.clear();
        String original = plain(c);
        feed(mc, c);
        String got = look(mc, 0);
        check(what, want.equals(got) && all(mc).size() == 1, got);
        if (events.size() != 1 || !events.get(0).equals(original)) check(what + ": event text", false, events);
    }

    private static void looks(Minecraft mc) throws Exception {
        one(mc, "join, pieces", join("Steve", "aqua", 5, 16), "§a§l+ §e(§b05§e/§b16§e) §bSteve");
        one(mc, "join, colour codes", text("§7Fuzuki_flan17§r§e has joined (§r§b12§r§e/§r§b16§r§e)!§r"), "§a§l+ §e(§b12§e/§b16§e) §7Fuzuki_flan17");
        one(mc, "join, x/8", join("Steve", "gold", 5, 8), "§a§l+ §e(§b5§e/§b8§e) §6Steve");
        one(mc, "join, x/100", join("Steve", "gold", 5, 100), "§a§l+ §e(§b005§e/§b100§e) §6Steve");
        one(mc, "join, hidden name (codes)", text("§b§kabcdefgh§r§e has joined (§b5§e/§b16§e)!"), "§a§l+ §e(§b05§e/§b16§e) §b§kabcdefgh");
        one(mc, "join, hidden name (pieces)", json(EXTRA + piece("xYz12", "aqua", ",\"obfuscated\":true") + ","
                + piece(" has joined (5/16)!", "yellow", "") + "]}"), "§a§l+ §e(§b05§e/§b16§e) §b§kxYz12");
        one(mc, "join, rank", text("§b[MVP§c+§b] Steve§e has joined (§b5§e/§b16§e)!"), "§a§l+ §e(§b05§e/§b16§e) §b[MVP§c+§b] Steve");
        one(mc, "quit", quit("Steve", "light_purple"), "§c§l- §dSteve");
        one(mc, "quit, colour codes", text("§aSteve§r§e has quit!§r"), "§c§l- §aSteve");
        one(mc, "start 5", starts(5), "§e§l* §aThe game starts in §b§l5 §aseconds!");
        one(mc, "start 1", starts(1), "§e§l* §aThe game starts in §b§l1 §asecond!");
        one(mc, "respawn 5", respawn(5), "§e§l* §aYou will respawn in §b§l5 §aseconds!");
        one(mc, "respawn 1", respawn(1), "§e§l* §aYou will respawn in §b§l1 §asecond!");
        one(mc, "cancelled", text("§cWe don't have enough players! Start cancelled."), "§e§l* §cStart cancelled.");
        Modules.hypLinePad.value = false;
        one(mc, "join, no zero", join("Steve", "aqua", 5, 16), "§a§l+ §e(§b5§e/§b16§e) §bSteve");
        Modules.hypLinePad.value = true;
        Modules.chatTimestamps.value = true;
        clear(mc);
        feed(mc, join("Steve", "aqua", 5, 16));
        feed(mc, join("Steve", "aqua", 5, 16));
        check("time and (x2)", all(mc).size() == 1 && plain(all(mc).get(0).getChatComponent()).matches("\\[\\d\\d:\\d\\d\\] \\+ \\(05/16\\) Steve \\(x2\\)"), texts(mc));
        Modules.chatTimestamps.value = false;
        // hover and click on the name stay
        clear(mc);
        feed(mc, json(EXTRA + piece("Steve", "aqua", ",\"hoverEvent\":{\"action\":\"show_text\",\"value\":\"hello\"},\"clickEvent\":{\"action\":\"suggest_command\",\"value\":\"/x\"}")
                + "," + piece(" has quit!", "yellow", "") + "]}"));
        boolean hover = false;
        for (IChatComponent c : all(mc).get(0).getChatComponent()) {
            if (c.getUnformattedTextForChat().equals("Steve")) hover = c.getChatStyle().getChatHoverEvent() != null && c.getChatStyle().getChatClickEvent() != null;
        }
        check("hover and click stay", hover, texts(mc));
    }

    private static void same(Minecraft mc, String what, IChatComponent c) throws Exception {
        clear(mc);
        feed(mc, c);
        check(what, all(mc).size() == 1 && all(mc).get(0).getChatComponent() == c, texts(mc));
    }

    private static void others(Minecraft mc) throws Exception {
        for (String s : new String[]{"§7Steve§7: The game starts in 5 seconds!", "§b[MVP§c+§b] Steve§f: Alex has joined (5/16)!",
                "§9Party §8> §bSteve§f: Alex has quit!", "§dFrom §bSteve§7: You will respawn in 5 seconds!",
                "§7Steve§7: We don't have enough players! Start cancelled.", "§7Steve§7: You are AFK. Move around to return from AFK.",
                "<Steve> The game starts in 5 seconds!", "§eSteve has joined the party.", "§2Guild > §bSteve §ejoined.",
                "§eYou will respawn because you still have a bed!", "§eSteve §7reconnected.", "§eThe game starts in 5 seconds! gg"}) {
            same(mc, "unchanged", text(s));
        }
        Modules.hypLineJoins.value = Modules.hypLineCount.value = false;
        same(mc, "joins off", join("Steve", "aqua", 5, 16));
        same(mc, "countdown off", starts(4));
        Modules.hypLineJoins.value = Modules.hypLineCount.value = true;
        Modules.hypixel.enabled = false;
        same(mc, "module off", join("Steve", "aqua", 5, 16));
        Modules.hypixel.enabled = true;
        HypixelCleanup.devOn = false;
        same(mc, "not Hypixel", join("Steve", "aqua", 5, 16));
        same(mc, "not Hypixel: AFK line", text("§cYou are AFK. Move around to return from AFK."));
        HypixelCleanup.devOn = true;

        clear(mc);
        feed(mc, text("§cYou are AFK. Move around to return from AFK."));
        check("AFK line hidden", all(mc).isEmpty(), texts(mc));
        Modules.hypAfkChat.value = false;
        same(mc, "AFK line shown when switched off", text("§cYou are AFK. Move around to return from AFK."));
        Modules.hypAfkChat.value = true;

        // translator on for every line, with its button: not on ours
        Modules.translatorOn.value = true;
        Modules.trScope.index = 1;
        clear(mc);
        feed(mc, join("Steve", "aqua", 5, 16));
        feed(mc, text("§eThe door opens very soon"));
        check("translator", look(mc, 1).equals("§a§l+ §e(§b05§e/§b16§e) §bSteve") && plain(all(mc).get(0).getChatComponent()).length() > 25, texts(mc));
        Modules.translatorOn.value = false;
        Modules.trScope.index = 0;
    }

    private static void folds(Minecraft mc, boolean custom) throws Exception {
        String p = custom ? "custom: " : "vanilla look: ";
        clear(mc);
        events.clear();
        feed(mc, text("§7Alex§7: hello"));
        for (int i = 5; i >= 3; i--) feed(mc, starts(i));
        feed(mc, join("Steve", "aqua", 15, 16));
        feed(mc, text("§7Alex§7: a long line that certainly needs more than one row in the chat box, because it goes on and on and on and on and on and on"));
        feed(mc, starts(2));
        feed(mc, text("§7Alex§7: gl"));
        feed(mc, starts(1));
        check(p + "countdown on one line", texts(mc).startsWith("Alex: hello | + (15/16) Steve | Alex: a long line")
                && texts(mc).endsWith("on and on | Alex: gl | * The game starts in 1 second!") && all(mc).size() == 5 && damage(mc) == null, texts(mc) + " damage=" + damage(mc));
        check(p + "events got every line", events.size() == 9 && events.contains("The game starts in 4 seconds!") && events.contains("Steve has joined (15/16)!"), events.size());
        feed(mc, starts(20));
        check(p + "a new countdown gets its own line", all(mc).size() == 6, all(mc).size());
        mc.ingameGUI.getChatGUI().refreshChat();   // every row is a new object now
        feed(mc, text("§7Alex§7: again"));
        feed(mc, starts(15));
        check(p + "after a refresh", all(mc).size() == 7 && look(mc, 0).contains("15") && !texts(mc).contains("20") && damage(mc) == null, texts(mc) + " damage=" + damage(mc));
        feed(mc, text("§cWe don't have enough players! Start cancelled."));
        feed(mc, starts(15));
        check(p + "after a cancel", all(mc).size() == 9 && damage(mc) == null, all(mc).size());

        clear(mc);
        for (int i = 5; i >= 4; i--) { feed(mc, respawn(i)); feed(mc, starts(i)); }
        check(p + "two countdowns side by side", texts(mc).equals("* You will respawn in 4 seconds! | * The game starts in 4 seconds!") && damage(mc) == null, texts(mc));
        feed(mc, starts(4));
        check(p + "same number (x2)", texts(mc).endsWith("* The game starts in 4 seconds! (x2)") && all(mc).size() == 2, texts(mc));
        feed(mc, starts(3));
        check(p + "goes on after (x2)", texts(mc).equals("* You will respawn in 4 seconds! | * The game starts in 3 seconds!") && damage(mc) == null, texts(mc) + " damage=" + damage(mc));
        clear(mc);
        feed(mc, starts(2));
        check(p + "after the chat was cleared", all(mc).size() == 1 && damage(mc) == null, texts(mc));

        clear(mc);
        Modules.hypFoldCount.value = false;
        feed(mc, starts(3));
        feed(mc, starts(2));
        check(p + "one line switched off", all(mc).size() == 2, texts(mc));
        Modules.hypFoldCount.value = true;

        clear(mc);
        feed(mc, join("Steve", "aqua", 5, 16));
        feed(mc, join("Alex", "gold", 6, 16));
        check(p + "joins stay apart", all(mc).size() == 2, texts(mc));
        Modules.hypFoldJoins.value = true;
        feed(mc, quit("Alex", "gold"));
        feed(mc, join("Herobrine", "red", 6, 16));
        check(p + "joins on one line", texts(mc).equals("+ (05/16) Steve | + (06/16) Herobrine") && damage(mc) == null, texts(mc));
        Modules.hypFoldJoins.value = false;
        // a line that other code prints while the same line is the newest still stacks and goes away as one
        clear(mc);
        Modules.chatTimestamps.value = true;
        feed(mc, starts(5));
        feed(mc, starts(4));
        check(p + "with the time in front", all(mc).size() == 1 && plain(all(mc).get(0).getChatComponent()).matches("\\[\\d\\d:\\d\\d\\] \\* The game starts in 4 seconds!"), texts(mc));
        Modules.chatTimestamps.value = false;
        clear(mc);
    }

    private static void filler(Minecraft mc, int n) {
        for (int i = 1; i <= n; i++) {
            feed(mc, text(i % 2 == 0 ? "§7Alex§7: message number " + i : "§9Party §8> §bAlex§f: party message " + i));
        }
    }

    /** The messages under the view, by the row at the bottom of the box. */
    private static String bottom(Minecraft mc) throws Exception {
        List<String> rows = new ArrayList<String>();
        for (ChatLine d : drawn(mc)) {
            String m = chat(mc).messageOf(d);
            if (FzChat.tab == FzChat.ALL || m.startsWith("Party > ")) rows.add(m);
        }
        return rows.get(scroll(mc));
    }

    private static void scrolled(Minecraft mc, String what, int up) throws Exception {
        chat(mc).resetScroll();
        feed(mc, text("§7Alex§7: before " + what));
        feed(mc, text("§9Party §8> §bAlex§f: before " + what));
        feed(mc, starts(30));
        if (up > 100) chat(mc).drawChat(mc.ingameGUI.getUpdateCounter());
        chat(mc).scroll(up);
        String was = bottom(mc);
        int from = scroll(mc);
        feed(mc, starts(28));
        feed(mc, starts(27));
        String fold = bottom(mc);
        if (up > 100) {
            check("scrolled up, " + what, fold.equals(was) && damage(mc) == null, was + " -> " + fold + " (" + from + " -> " + scroll(mc) + ")");
            return;
        }
        feed(mc, text("§7Alex§7: between"));
        feed(mc, starts(26));
        String after = bottom(mc);
        check("scrolled up, " + what, fold.equals(was) && after.equals(was) && from > 0 && damage(mc) == null,
                was + " -> " + fold + " -> " + after + " (" + from + " -> " + scroll(mc) + ") damage=" + damage(mc));
    }

    private static void speed(Minecraft mc) throws Exception {
        clear(mc);
        filler(mc, 3000);
        feed(mc, starts(60));
        mc.ingameGUI.getChatGUI().drawChat(mc.ingameGUI.getUpdateCounter());
        long t = System.nanoTime();
        for (int i = 59; i >= 10; i--) feed(mc, starts(i));
        double ms = (System.nanoTime() - t) / 50e6;
        check("3000 lines of history", ms < 2 && all(mc).size() > 1000 && look(mc, 1).contains("3000"), String.format("%.3f ms per line, %d lines kept", ms, all(mc).size()));
        clear(mc);
    }

    // ------------------------------------------------------------------ titles

    private static String titleText(Minecraft mc) throws Exception {
        return "title=" + field(GuiIngame.class, mc.ingameGUI, "displayedTitle", "field_175201_x")
                + " sub=" + field(GuiIngame.class, mc.ingameGUI, "displayedSubTitle", "field_175200_y");
    }

    private static S45PacketTitle title(String s) { return new S45PacketTitle(S45PacketTitle.Type.TITLE, text(s)); }

    private static S45PacketTitle sub(String s) { return new S45PacketTitle(S45PacketTitle.Type.SUBTITLE, text(s)); }

    private static void titles(Minecraft mc, String what, String want, S45PacketTitle... packets) throws Exception {
        mc.ingameGUI.displayTitle(null, null, -1, -1, -1);   // away with the last one
        try { Thread.sleep(350); } catch (InterruptedException ignored) { }
        for (S45PacketTitle p : packets) mc.getNetHandler().handleTitle(p);
        check(what, titleText(mc).equals(want), titleText(mc));
    }

    private static void titles(Minecraft mc) throws Exception {
        String none = "title= sub=";
        titles(mc, "AFK title + subtitle", none, title("§cYou are AFK"), sub("§eMove around to return from AFK."));
        titles(mc, "AFK subtitle first", none, sub("§eMove around to return from AFK."), title("§cYou are AFK"));
        titles(mc, "AFK with codes in the words", none, title("§c§lYou are §r§4§lA§c§lFK§r"), sub("§7Move around §fto return from §lAFK§r§7."));
        titles(mc, "AFK in pieces", none, new S45PacketTitle(S45PacketTitle.Type.TITLE, json(EXTRA + piece("You are ", "red", "") + "," + piece("AFK", "dark_red", ",\"bold\":true") + "]}")),
                new S45PacketTitle(S45PacketTitle.Type.SUBTITLE, json(EXTRA + piece("Move around to return ", "yellow", "") + "," + piece("from AFK.", "yellow", "") + "]}")));
        titles(mc, "AFK with another subtitle after", none, title("§cYou are AFK"), sub("§7something else"));
        titles(mc, "AFK with another subtitle before", none, sub("§7something else"), title("§cYou are AFK"));
        titles(mc, "subtitle before a normal title stays", "title=§a§lVICTORY!§r sub=§7You were the last team standing!§r", sub("§7You were the last team standing!"), title("§a§lVICTORY!"));
        titles(mc, "normal title after AFK", "title=§aFIGHT!§r sub=§7go§r", title("§cYou are AFK"), title("§aFIGHT!"), sub("§7go"));
        titles(mc, "bed destroyed", "title=§cBED DESTROYED!§r sub=§fYou will no longer respawn!§r", title("§cBED DESTROYED!"), sub("§fYou will no longer respawn!"));
        titles(mc, "name with AFK", "title=§aAFK_Steve won!§r sub=§7AFK Guy was 2nd§r", title("§aAFK_Steve won!"), sub("§7AFK Guy was 2nd"));
        Modules.hypAfk.value = false;
        titles(mc, "switched off", "title=§cYou are AFK§r sub=§eMove around to return from AFK.§r", title("§cYou are AFK"), sub("§eMove around to return from AFK."));
        Modules.hypAfk.value = true;
        mc.ingameGUI.displayTitle(null, null, -1, -1, -1);
    }

    /** As the packets really come: from another thread, which hands them to the game thread. */
    private static void titlesFromNetwork(final Minecraft mc) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                for (S45PacketTitle p : new S45PacketTitle[]{title("§cYou are AFK"), sub("§eMove around to return from AFK.")}) {
                    try {
                        mc.getNetHandler().handleTitle(p);
                    } catch (Throwable handedOver) {
                        // ThreadQuickExitException: queued for the game thread
                        LOG.info("hychat title handed over: " + handedOver.getClass().getSimpleName());
                    }
                }
            }
        }, "hychat-net");
        t.start();
    }

    // ------------------------------------------------------------------ pictures

    private static void scene(Minecraft mc) {
        String[] names = {"Fuzuki_flan17", "Steve", "Alex", "Herobrine", "Notch_fan", "Zuri", "Efe", "Makena"};
        String[] colors = {"aqua", "green", "gray", "gold", "gray", "aqua", "light_purple", "green"};
        for (int i = 0; i < names.length; i++) feed(mc, join(names[i], colors[i], i + 5, 16));
        feed(mc, quit("Alex", "gray"));
        feed(mc, text("§b§kabcdefgh§r§e has joined (§b12§e/§b16§e)!"));
        feed(mc, text("§cWe don't have enough players! Start cancelled."));
        feed(mc, text("§b[MVP§c+§b] Steve§f: The game starts in 5 seconds!"));
        for (int i = 5; i >= 3; i--) feed(mc, starts(i));
        feed(mc, text("§7Alex§7: gl hf"));
        feed(mc, starts(2));
        for (int i = 5; i >= 4; i--) feed(mc, respawn(i));
    }

    private static void shot(Minecraft mc, String name) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot " + name);
    }
}
