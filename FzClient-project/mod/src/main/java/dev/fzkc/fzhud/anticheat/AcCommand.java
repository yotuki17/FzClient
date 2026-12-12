package dev.fzkc.fzhud.anticheat;

import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.ChatComponentText;

import java.util.List;

/** /fzac: the players flagged by the cheat detection (Overlay) in this world, with what was seen. Client side only. */
public class AcCommand extends CommandBase {
    @Override public String getCommandName() { return "fzac"; }

    @Override public String getCommandUsage(ICommandSender sender) { return "/fzac"; }

    @Override public int getRequiredPermissionLevel() { return 0; }

    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) return;
        List<String> lines = AntiCheat.listLines();
        if (lines.isEmpty()) {
            mc.thePlayer.addChatMessage(new ChatComponentText(AntiCheat.PREFIX + Lang.t("怪しいプレイヤーはまだいません")));
            return;
        }
        mc.thePlayer.addChatMessage(new ChatComponentText(AntiCheat.PREFIX + Lang.t("チート検知で見つけたプレイヤー")));
        for (String l : lines) mc.thePlayer.addChatMessage(new ChatComponentText(" " + l));
    }
}
