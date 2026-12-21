package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.chat.Romaji;
import dev.fzkc.fzhud.chat.RomajiDict;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.client.ClientCommandHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Dev check (-Dfzclient.uitest=romajidict): the romaji conversion's own dictionary (/jdict). Google is replaced by a
 * stub that answers "[hiragana]", so nothing goes to the network: dictionary words come out as written and never
 * reach the stub, the chat preview and Enter, other people's lines, the file (also edited by hand), the off switch.
 */
public final class RomajiDictTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;
    private static final List<String> calls = Collections.synchronizedList(new ArrayList<String>());

    private RomajiDictTest() {}

    private static void check(String what, boolean ok, Object got) {
        if (ok) pass++; else fail++;
        LOG.info("romajidict " + (ok ? "PASS " : "FAIL ") + what + " (got " + got + ")");
    }

    private static void cmd(Minecraft mc, String line) {
        try {
            ClientCommandHandler.instance.executeCommand(mc.thePlayer, line);
        } catch (Throwable e) {
            LOG.error("romajidict command " + line, e);
            fail++;
        }
    }

    /** Converts like Enter would (Google is the stub) and checks the text and whether the stub was asked. */
    private static void conv(String in, String want, Boolean googleAsked) {
        calls.clear();
        String got = Romaji.devConvert(in, false);
        boolean ok = Objects.equals(got, want) && (googleAsked == null || googleAsked == !calls.isEmpty());
        check("\"" + in + "\" -> " + want + (googleAsked == null ? "" : googleAsked ? " (asks Google)" : " (no Google)"), ok,
                got + " calls=" + calls);
    }

    private static void pressKey(int key, char ch) {
        try {
            java.lang.reflect.Field f = org.lwjgl.input.Keyboard.class.getDeclaredField("readBuffer");
            f.setAccessible(true);
            java.nio.ByteBuffer b = (java.nio.ByteBuffer) f.get(null);
            b.compact();
            long t = System.nanoTime();
            b.putInt(key).put((byte) 1).putInt(ch).putLong(t).put((byte) 0);
            b.putInt(key).put((byte) 0).putInt(0).putLong(t + 1000).put((byte) 0);
            b.flip();
        } catch (Throwable e) {
            LOG.error("romajidict pressKey", e);
        }
    }

    private static String sentTail(Minecraft mc) {
        List<String> s = mc.ingameGUI.getChatGUI().getSentMessages();
        return s.isEmpty() ? "(none)" : s.get(s.size() - 1);
    }

    @SuppressWarnings("unchecked")
    private static List<String> chatLines(Minecraft mc) {
        List<String> out = new ArrayList<>();
        try {
            java.lang.reflect.Field f = null;
            for (String n : new String[]{"chatLines", "field_146252_h"}) {
                try { f = net.minecraft.client.gui.GuiNewChat.class.getDeclaredField(n); break; } catch (NoSuchFieldException ignored) { }
            }
            f.setAccessible(true);
            for (net.minecraft.client.gui.ChatLine l : (List<net.minecraft.client.gui.ChatLine>) f.get(mc.ingameGUI.getChatGUI())) {
                out.add(EnumChatFormatting.getTextWithoutFormattingCodes(l.getChatComponent().getUnformattedText()));
            }
        } catch (Throwable e) {
            LOG.error("romajidict chatLines", e);
        }
        return out;
    }

    private static boolean chatHas(Minecraft mc, String s) {
        for (String l : chatLines(mc)) if (l.contains(s)) return true;
        return false;
    }

    private static void serverChat(Minecraft mc, String text) {
        mc.getNetHandler().handleChat(new net.minecraft.network.play.server.S02PacketChat(new ChatComponentText(text), (byte) 0));
    }

    private static GuiTextField field(Minecraft mc) {
        return mc.currentScreen instanceof GuiChat ? dev.fzkc.fzhud.chat.JapaneseInput.chatField((GuiChat) mc.currentScreen) : null;
    }

    public static void tick(Minecraft mc, int w) {
        if (w == 40) {
            Romaji.devGoogle = h -> { calls.add(h); return "[" + h + "]"; };
            Romaji.devReset();
            Modules.chat.enabled = Modules.translate.enabled = true;
            Modules.romajiOn.value = true;
            Modules.romajiKanji.value = true;
            Modules.romajiIncoming.value = true;
            Modules.romajiDict.value = true;
            Modules.romajiAscii.value = false;
            Modules.translatorOn.value = false;
            RomajiDict.devClear();
            cmd(mc, "/jdict add fzk ふづき");
            cmd(mc, "/jdict add kusa 草");
            cmd(mc, "/jdict add Nemui 眠い");   // capital in the typed word: stored lower-cased
            cmd(mc, "/jdict keep sore");
            cmd(mc, "/jdict add u you");
            cmd(mc, "/jdict add b@d x");        // not a word you can type: refused
            cmd(mc, "/fzdict add wkwk わくわく"); // an alias
        }
        if (w == 45) {
            check("entries stored", "ふづき".equals(RomajiDict.devGet("fzk")) && "眠い".equals(RomajiDict.devGet("nemui"))
                    && "sore".equals(RomajiDict.devGet("sore")) && "わくわく".equals(RomajiDict.devGet("wkwk")),
                    RomajiDict.devGet("fzk") + "," + RomajiDict.devGet("nemui") + "," + RomajiDict.devGet("sore") + "," + RomajiDict.devGet("wkwk"));
            check("invalid word refused", RomajiDict.devGet("b@d") == null, RomajiDict.devGet("b@d"));
            conv("fzk", "ふづき", false);
            conv("nemui", "眠い", false);
            conv("fzk!", "ふづき！", false);
            conv("kyou ha nemui", "[きょうは]眠い", true);
            conv("fzk daisuki", "ふづき[だいすき]", true);
            conv("sore ikuyo", "sore [いくよ]", true);
            conv("kusa w", "草 w", false);
            conv("fzk is cool", "ふづき is cool", false);
            conv("u ikuyo", "you [いくよ]", true);
            conv("u are cool", "you are cool", false);   // only a plain-text swap on an English line
            conv("/pc fzk", "/pc ふづき", false);
            conv("Fzk", null, null);
            conv("/jdict add x y", null, null);
            conv("hello there", null, null);
            conv("arigatou", "[ありがとう]", true);
            // dictionary text never reaches Google
            calls.clear();
            Romaji.devConvert("kyou ha fzk to kusa nemui", false);
            boolean leaked = false;
            for (String c : new ArrayList<>(calls)) if (c.contains("ふづき") || c.contains("草") || c.contains("眠い")) leaked = true;
            check("dictionary words never sent to Google", !leaked && !calls.isEmpty(), calls);
        }
        if (w == 50) {
            File f = RomajiDict.devFile();
            String body = "";
            try { body = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); } catch (Exception e) { body = e.toString(); }
            check("file saved as UTF-8", f.exists() && body.contains("kusa = 草") && body.contains("sore = sore") && body.contains("nemui = 眠い"),
                    f.getName() + " " + body.replace("\n", " | "));
        }
        // the chat box: preview, then Enter
        if (w == 55) mc.displayGuiScreen(new GuiChat());
        if (w == 58) { GuiTextField tf = field(mc); if (tf != null) tf.setText("kyou ha nemui"); }
        if (w == 80) check("preview with Google part", "[きょうは]眠い".equals(Romaji.devPreview()), Romaji.devPreview());
        if (w == 82) pressKey(org.lwjgl.input.Keyboard.KEY_RETURN, '\r');
        if (w == 92) check("Enter sends it", "[きょうは]眠い".equals(sentTail(mc)) && mc.currentScreen == null,
                sentTail(mc) + " screen=" + mc.currentScreen);
        if (w == 100) { mc.displayGuiScreen(new GuiChat()); calls.clear(); }
        if (w == 103) { GuiTextField tf = field(mc); if (tf != null) tf.setText("fzk"); }
        if (w == 106) check("preview of a dictionary word at once", "ふづき".equals(Romaji.devPreview()), Romaji.devPreview());
        if (w == 107) pressKey(org.lwjgl.input.Keyboard.KEY_RETURN, '\r');
        if (w == 109) check("Enter sends it at once, no Google", "ふづき".equals(sentTail(mc)) && mc.currentScreen == null && calls.isEmpty(),
                sentTail(mc) + " screen=" + mc.currentScreen + " calls=" + calls);
        // other people's lines
        if (w == 120) {
            serverChat(mc, "§7Hanako§7: fzk nemui");
            serverChat(mc, "§7Bob§7: sore ikuyo");
            serverChat(mc, "§a[VIP] Bob§f: fzk is cool");
        }
        if (w == 150) {
            check("incoming dictionary words", chatHas(mc, "Hanako: ふづき眠い(fzk nemui)"), chatLines(mc).subList(0, Math.min(4, chatLines(mc).size())));
            check("incoming keep word", chatHas(mc, "Bob: sore [いくよ](sore ikuyo)"), "");
            check("incoming English line left alone", chatHas(mc, "Bob: fzk is cool") && !chatHas(mc, "ふづき is cool"), "");
        }
        // edited by hand (Notepad): picked up within a second
        if (w == 160) {
            File f = RomajiDict.devFile();
            try {
                Files.write(f.toPath(), "\nnemui = ねむい\nhas space = x\n# comment\n".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
                f.setLastModified(System.currentTimeMillis() + 2000);
            } catch (Exception e) {
                LOG.error("romajidict hand edit", e);
            }
        }
        if (w == 195) {
            conv("nemui", "ねむい", false);
            check("bad hand-written line skipped", RomajiDict.devGet("has") == null && RomajiDict.devGet("has space") == null, RomajiDict.devGet("has"));
            cmd(mc, "/jdict remove fzk");
            conv("fzk", null, null);
            cmd(mc, "/jdict list");
            cmd(mc, "/jdict test kusa desu");
            cmd(mc, "/jdict");
        }
        if (w == 200) {
            check("/jdict list shows the words", chatHas(mc, "kusa → 草") && chatHas(mc, "sore ("), "");
            check("/jdict test", chatHas(mc, "→ 草です"), "");
            Modules.romajiDict.value = false;
            conv("kusa w", "[くさ] w", true);
            conv("sore ikuyo", "[それいくよ]", true);
            Modules.romajiDict.value = true;
            conv("kusa w", "草 w", false);
        }
        if (w == 210) {
            RomajiDict.devClear();
            Romaji.devGoogle = null;
            Romaji.devReset();
            LOG.info("romajidict result: " + pass + " pass, " + fail + " fail");
            LOG.info("romajidict done");
            mc.shutdown();
        }
    }
}
