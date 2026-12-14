package dev.fzkc.fzhud.billiards.net;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.client.BilliardGate;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.gui.BilliardRoomScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardScreen;
import dev.fzkc.fzhud.gui.Ui;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * A billiards invite as it reaches the player: a chat line with [参加] / [断る] (a hidden /fzbilliards command with
 * an id, like the translator's buttons; ids run out with the invite after 5 min) and a small box with Y / N, as
 * for party invites. Invites that come while billiards is not allowed (in a game) wait and show on return.
 */
public final class BilliardInvites {
    private BilliardInvites() {}

    private static final long LIFE = 5 * 60 * 1000L;
    private static final Map<Integer, BilliardSession.Invite> IDS = new HashMap<Integer, BilliardSession.Invite>();
    private static final List<BilliardSession.Invite> HELD = new ArrayList<BilliardSession.Invite>();
    private static int nextId = 1;
    /** The box (null = none) and when it went up. */
    private static BilliardSession.Invite popup;
    private static int popupId;
    private static long popupAt, popupUntil;

    /** A new invite (on the client thread). */
    public static void show(BilliardSession.Invite inv) {
        if (System.currentTimeMillis() - inv.at > LIFE) return;
        if (!BilliardGate.allowed()) {
            HELD.add(inv);
            return;
        }
        announce(inv);
    }

    private static void announce(BilliardSession.Invite inv) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.ingameGUI == null) return;
        int id = nextId++;
        IDS.put(id, inv);
        IChatComponent line = new ChatComponentText(BilliardSession.PREFIX + Lang.f("{0} からビリヤードの招待", "§e" + inv.name + "§r") + " ");
        line.appendSibling(button("§a§l[" + Lang.t("参加") + "]", "/fzbilliards accept " + id, Lang.t("クリックで部屋に入る")));
        line.appendSibling(new ChatComponentText(" "));
        line.appendSibling(button("§c§l[" + Lang.t("断る") + "]", "/fzbilliards decline " + id, Lang.t("クリックで断る")));
        mc.ingameGUI.getChatGUI().printChatMessage(line);
        if (Modules.chatPopupTime.get() > 0) {
            popup = inv;
            popupId = id;
            popupAt = System.currentTimeMillis();
            popupUntil = popupAt + (long) (Modules.chatPopupTime.get() * 1000);
        }
    }

    private static IChatComponent button(String label, String cmd, String hover) {
        ChatComponentText b = new ChatComponentText(label);
        b.setChatStyle(new ChatStyle()
                .setChatClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                .setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ChatComponentText("§7" + hover))));
        return b;
    }

    /** Every tick: held invites once allowed again, old ids out. */
    public static void tick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<Integer, BilliardSession.Invite>> it = IDS.entrySet().iterator(); it.hasNext(); ) {
            if (now - it.next().getValue().at > LIFE) it.remove();
        }
        if (!HELD.isEmpty() && BilliardGate.allowed()) {
            List<BilliardSession.Invite> l = new ArrayList<BilliardSession.Invite>(HELD);
            HELD.clear();
            for (BilliardSession.Invite i : l) if (now - i.at < LIFE) announce(i);
        }
        if (popup != null && (now > popupUntil || !BilliardGate.allowed())) popup = null;
    }

    public static void clear() {
        IDS.clear();
        HELD.clear();
        popup = null;
    }

    static void accept(int id) {
        final BilliardSession.Invite inv = IDS.get(id);
        if (inv == null || System.currentTimeMillis() - inv.at > LIFE) {
            BilliardSession.say("§7" + Lang.t("この招待は期限切れです"));
            return;
        }
        if (!BilliardGate.onlineAllowed()) {
            BilliardSession.say("§c" + Lang.t("ロビーでのみ遊べます"));
            return;
        }
        IDS.remove(id);
        if (popup == inv) popup = null;
        BilliardSession.joinRoom(inv.code, e -> {
            String t = BilliardScreen.errorText(e, false);
            if (t != null) {
                BilliardSession.say("§c" + t);
                BilliardSession.dropInvite(inv);
                return;
            }
            Minecraft mc = Minecraft.getMinecraft();
            if (mc.currentScreen == null || mc.currentScreen instanceof BilliardScreen) mc.displayGuiScreen(new BilliardRoomScreen(null));
        });
    }

    static void decline(int id) {
        BilliardSession.Invite inv = IDS.remove(id);
        if (inv == null) return;
        if (popup == inv) popup = null;
        BilliardSession.decline(inv);
        BilliardSession.say("§7" + Lang.t("招待を断りました"));
    }

    /** Y / N for the box (only with no screen open, like the party invite box). */
    public static void onKey() {
        Minecraft mc = Minecraft.getMinecraft();
        if (popup == null || mc.currentScreen != null || !Keyboard.getEventKeyState() || Keyboard.isRepeatEvent()) return;
        int k = Keyboard.getEventKey();
        if (k == Keyboard.KEY_Y) accept(popupId);
        else if (k == Keyboard.KEY_N) decline(popupId);
    }

    public static void renderPopup(ScaledResolution sr) {
        BilliardSession.Invite r = popup;
        Minecraft mc = Minecraft.getMinecraft();
        if (r == null || mc.gameSettings.hideGUI) return;
        long now = System.currentTimeMillis();
        float in = Math.min(1f, (now - popupAt) / 180f);
        float o = in * Math.min(1f, (popupUntil - now) / 300f);
        if (o <= 0.02f) return;
        Ui.refresh();
        String title = Lang.t("ビリヤードの招待");
        String keys = "§a[Y] §f" + Lang.t("参加") + "   §c[N] §f" + Lang.t("断る");
        float w = Math.max(150, Math.max(R.width(r.name), R.width(keys)) + 20), h = 46;
        float x = sr.getScaledWidth() - w - 6;
        float y = sr.getScaledHeight() / 3f - (1f - in) * 8f;
        R.rounded(x, y, w, h, Ui.rad(6f), R.alpha(0xD0101418, o));
        R.roundedOutline(x, y, w, h, Ui.rad(6f), 1f, R.alpha(Ui.accentA(0xA0), o));
        R.text("§l" + title, x + 8, y + 6, R.alpha(Ui.accent, o));
        R.text(r.name, x + 8, y + 18, R.alpha(0xFFFFFFFF, o));
        R.text(keys, x + 8, y + 31, R.alpha(0xFFFFFFFF, o));
        float total = Math.max(1f, popupUntil - popupAt);
        R.rect(x + 6, y + h - 3, (w - 12) * Math.max(0f, (popupUntil - now) / total), 1.5f, R.alpha(Ui.accent, o));
    }

    /** /fzbilliards accept|decline <id>: behind the chat buttons. */
    public static class Command extends CommandBase {
        @Override public String getCommandName() { return "fzbilliards"; }

        @Override public String getCommandUsage(ICommandSender sender) { return "/fzbilliards accept|decline <id>"; }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            if (args.length < 2) return;
            int id;
            try {
                id = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                return;
            }
            if ("accept".equalsIgnoreCase(args[0])) accept(id);
            else if ("decline".equalsIgnoreCase(args[0])) decline(id);
        }
    }
}
