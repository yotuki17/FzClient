package dev.fzkc.fzhud.anticheat;

import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;

import java.util.List;
import java.util.Locale;

/**
 * /fzac: the players flagged by the cheat detection (Overlay) in this world, with what was seen. Client side only.
 * /fzac debug: status on the screen; /fzac rec [name]: record to a local file; /fzac replay: what the replay
 * detection sees; /fzac help.
 */
public class AcCommand extends CommandBase {
    @Override public String getCommandName() { return "fzac"; }

    @Override public String getCommandUsage(ICommandSender sender) { return "/fzac [debug|rec [name]|replay|help]"; }

    @Override public int getRequiredPermissionLevel() { return 0; }

    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

    @Override
    public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
        return args.length == 1 ? getListOfStringsMatchingLastWord(args, "debug", "rec", "replay", "help") : null;
    }

    private static void say(Minecraft mc, String s) {
        mc.thePlayer.addChatMessage(new ChatComponentText(s));
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) return;
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help")) {
            say(mc, AntiCheat.PREFIX + "/fzac §7- " + Lang.t("チート検知で見つけた人と理由を出す"));
            say(mc, AntiCheat.PREFIX + "/fzac debug §7- " + Lang.t("動いているか・止まっている理由・怪しい人の判定の進み具合を画面に出す (もう一度で消す)"));
            say(mc, AntiCheat.PREFIX + Lang.t("/fzac rec [名前]") + " §7- " + Lang.t("見ている人の動きをファイルに記録する (調整用・自分のPCだけ・もう一度で止める)"));
            say(mc, AntiCheat.PREFIX + "/fzac replay §7- " + Lang.t("リプレイの判定に使った情報を出す"));
            return;
        }
        if (sub.equals("debug")) {
            AntiCheat.debug = !AntiCheat.debug;
            // the panel is a HUD element (movable in the HUD editor): switched off there, it would show nothing
            if (AntiCheat.debug && AcDebugHud.instance != null) AcDebugHud.instance.enabled = true;
            say(mc, AntiCheat.PREFIX + Lang.t(AntiCheat.debug ? "チート検知の状態表示: オン" : "チート検知の状態表示: オフ"));
            return;
        }
        if (sub.equals("rec")) {
            AntiCheat.toggleRecording(mc, args.length > 1 ? args[1] : null);
            return;
        }
        if (sub.equals("replay")) {
            say(mc, AntiCheat.PREFIX + Lang.t("リプレイの判定に使った情報"));
            for (String l : ReplayState.describe(mc)) say(mc, " §7" + l);
            for (String l : AntiCheat.playerLines(mc, 6)) say(mc, " §8" + l);
            return;
        }
        List<String> lines = AntiCheat.listLines();
        if (lines.isEmpty()) {
            say(mc, AntiCheat.PREFIX + Lang.t("怪しいプレイヤーはまだいません") + " §8(" + Lang.t("/fzac debug で状態を表示") + ")");
            return;
        }
        say(mc, AntiCheat.PREFIX + Lang.t("チート検知で見つけたプレイヤー"));
        for (String l : lines) say(mc, " " + l);
    }
}
