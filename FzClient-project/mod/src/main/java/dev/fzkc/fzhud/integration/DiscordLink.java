package dev.fzkc.fzhud.integration;

import dev.fzkc.fzhud.util.Lang;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;

import java.math.BigInteger;
import java.security.SecureRandom;

/**
 * /fzlink &lt;code&gt;: links this Minecraft account to a Discord account. The code comes from the FzClient bot's
 * /fzclient-link in Discord; the game proves it is this account the same way the cosmetics do (a Mojang session
 * "join" the server checks), and the server links the two (and gives the FzClient role in FzClient's server).
 */
public final class DiscordLink {
    private DiscordLink() {}

    private static volatile boolean busy;

    public static class Command extends CommandBase {
        @Override public String getCommandName() { return "fzlink"; }

        @Override public String getCommandUsage(ICommandSender sender) { return Lang.t("/fzlink <Discord で /fzclient-link を使って出た6桁のコード>"); }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            String code = args.length == 1 ? args[0].trim() : "";
            if (!code.matches("\\d{6}")) {
                say(EnumChatFormatting.GRAY, Lang.t("使い方: Discord で FzClient bot の /fzclient-link を使い、出てきた6桁のコードを /fzlink 123456 のように入力"));
                return;
            }
            if (busy) return;
            busy = true;
            say(EnumChatFormatting.GRAY, Lang.t("Discord と連携しています…"));
            Thread t = new Thread(() -> {
                try {
                    link(code);
                } finally {
                    busy = false;
                }
            }, "FzClient-DiscordLink");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void link(String code) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            com.mojang.authlib.GameProfile profile = mc.getSession().getProfile();
            String token = mc.getSession().getToken();
            if (profile == null || profile.getId() == null || token == null || token.length() < 20) {
                say(EnumChatFormatting.RED, Lang.t("Microsoft アカウントでログインしているときだけ連携できます"));
                return;
            }
            String serverId = new BigInteger(130, new SecureRandom()).toString(16);
            mc.getSessionService().joinServer(profile, token, serverId);
            JsonObject body = new JsonObject();
            body.addProperty("name", profile.getName());
            body.addProperty("serverId", serverId);
            body.addProperty("code", code);
            JsonObject r = FzUsers.post("/link", body);
            if (r != null && r.has("ok")) {
                // cosmetics need the link: on at once, without a restart (the publish that follows checks it again).
                // Linked for sure now, so an older answer still on its way ("not linked") is dropped.
                dev.fzkc.fzhud.cosmetic.Cosmetics.answer(profile.getId(), true, System.currentTimeMillis());
                String role = r.has("role") ? r.get("role").getAsString() : "";
                if ("granted".equals(role)) say(EnumChatFormatting.GREEN, Lang.t("Discord と連携しました！Member ロールを付けました"));
                else if ("not_member".equals(role)) say(EnumChatFormatting.GREEN, Lang.t("Discord と連携しました！FzClient の Discord サーバーに入ってから /fzclient-link をもう一度使うとロールが付きます"));
                else say(EnumChatFormatting.GREEN, Lang.t("Discord と連携しました！"));
                return;
            }
            String err = r != null && r.has("error") ? r.get("error").getAsString() : "";
            if ("unknown code".equals(err) || "bad code".equals(err)) say(EnumChatFormatting.RED, Lang.t("コードが違うか、期限（10分）が切れています。Discord で /fzclient-link をやり直してね"));
            else if ("not verified".equals(err)) say(EnumChatFormatting.RED, Lang.t("アカウントの確認に失敗しました。少ししてからもう一度試してね"));
            else say(EnumChatFormatting.RED, Lang.t("連携できませんでした。少ししてからもう一度試してね"));
        } catch (Throwable e) {
            say(EnumChatFormatting.RED, Lang.t("連携できませんでした。少ししてからもう一度試してね"));
        }
    }

    private static void say(EnumChatFormatting color, String msg) {
        final Minecraft mc = Minecraft.getMinecraft();
        final ChatComponentText c = new ChatComponentText(EnumChatFormatting.AQUA + "[FzClient] " + color + msg);
        mc.addScheduledTask(() -> {
            if (mc.ingameGUI != null) mc.ingameGUI.getChatGUI().printChatMessage(c);
        });
    }
}
